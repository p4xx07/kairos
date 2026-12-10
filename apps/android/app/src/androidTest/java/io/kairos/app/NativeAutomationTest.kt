package io.ripiano.app

import android.content.res.Configuration
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class NativeAutomationTest {
    private val tag = "11111111-1111-1111-1111-111111111111"
    private val sender = "22222222-2222-2222-2222-222222222222"
    private val type = "33333333-3333-3333-3333-333333333333"
    private val path = "44444444-4444-4444-4444-444444444444"
    private val field = "55555555-5555-5555-5555-555555555555"
    private val flag = "66666666-6666-6666-6666-666666666666"
    private val account = "77777777-7777-7777-7777-777777777777"

    private fun text(locale: Locale): NativeAutomationText {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val configuration = Configuration(context.resources.configuration).apply { setLocale(locale) }
        return NativeAutomationText(context.createConfigurationContext(configuration).resources)
    }

    private val english get() = text(Locale.ENGLISH)
    private val italian get() = text(Locale.ITALIAN)

    private val names = NativeWorkflowNames(
        items = mapOf(tag to "Bills", sender to "ACME Energy", type to "Invoice", path to "By year"),
        fields = mapOf(field to NativeCustomField(field, "Amount", "number", null), flag to NativeCustomField(flag, "Paid", "boolean", null)),
        people = mapOf(3 to "anna"), groups = mapOf(7 to "Family"))

    private fun draft(flow: NativeWorkflow, days: String = flow.scheduleDays.toString(), order: String = flow.order.toString(),
                      passwords: String = "", clear: Boolean = false) = NativeWorkflowDraft(flow, days, order, passwords, clear)

    private val kinds = mapOf(field to "number", flag to "boolean")

    // ---- Workflow parsing ----

    @Test fun parsesWorkflowsRunsAndCountsFailures() {
        val json = JSONObject().put("workflows", JSONArray().put(JSONObject()
            .put("id", "w1").put("name", "Bills").put("enabled", false).put("order", 4).put("trigger", "scheduled")
            .put("schedule_field", "document_date").put("schedule_days", -7).put("filter_sources", JSONArray().put("email"))
            .put("filter_tag_id", JSONObject.NULL).put("filter_correspondent_id", sender).put("add_tag_ids", JSONArray().put(tag))
            .put("set_custom_fields", JSONArray().put(JSONObject().put("field_id", flag).put("value", true))
                .put(JSONObject().put("field_id", field).put("value", "12.5")))
            .put("share_with", JSONArray().put(JSONObject().put("kind", "group").put("id", 7).put("level", "edit"))
                .put(JSONObject().put("kind", "robot").put("id", 1).put("level", "view")))
            .put("pdf_password_count", 2)))
            .put("runs", JSONArray()
                .put(JSONObject().put("id", "r1").put("workflow", "Bills").put("document", JSONObject().put("id", "d1").put("title", "Gas"))
                    .put("trigger", "added").put("status", "failed").put("detail", "Webhook refused").put("created_at", "2026-12-09T10:15:00+00:00"))
                .put(JSONObject().put("id", "r2").put("workflow", "Bills").put("document", JSONObject().put("id", "d2").put("title", "Water"))
                    .put("status", "applied")))
        val parsed = NativeWorkflows.fromJson(json)
        val flow = parsed.workflows.single()
        assertFalse(flow.enabled)
        assertEquals("scheduled", flow.trigger)
        assertEquals(-7, flow.scheduleDays)
        assertEquals("", flow.filterTagId)
        assertEquals(sender, flow.filterCorrespondentId)
        assertEquals(listOf(NativeWorkflowFieldValue(flag, "true", boolean = true), NativeWorkflowFieldValue(field, "12.5")), flow.setCustomFields)
        assertEquals(listOf(NativeWorkflowShare("group", 7, "edit")), flow.shareWith)
        assertEquals(2, flow.pdfPasswordCount)
        assertEquals(2, parsed.runs.size)
        assertEquals(1, parsed.failures)
        assertEquals("d1", parsed.runs[0].documentId)
        assertTrue(parsed.runs[0].failed)
    }

    @Test fun unknownTriggerAndMissingIdsAreSafe() {
        val parsed = NativeWorkflows.fromJson(JSONObject().put("workflows", JSONArray()
            .put(JSONObject().put("name", "No id"))
            .put(JSONObject().put("id", "w").put("trigger", "hourly").put("schedule_field", "?"))))
        assertEquals(1, parsed.workflows.size)
        assertEquals("added", parsed.workflows[0].trigger)
        assertEquals("created", parsed.workflows[0].scheduleField)
        assertTrue(NativeWorkflows.fromJson(JSONObject()).runs.isEmpty())
    }

    @Test fun runNowResultParses() {
        val missed = NativeWorkflowRunResult.fromJson(JSONObject().put("matched", false).put("detail", "Does not match"))
        assertFalse(missed.matched)
        assertEquals("Does not match", missed.detail)
        assertNull(missed.run)
        val hit = NativeWorkflowRunResult.fromJson(JSONObject().put("matched", true).put("run", JSONObject().put("id", "r").put("status", "skipped")))
        assertEquals("skipped", hit.run?.status)
    }

    // ---- Workflow requests ----

    @Test fun workflowBodyMirrorsThePwa() {
        val flow = NativeWorkflow(id = "", name = "  Bills  ", addTagIds = listOf(tag, tag), setCorrespondentId = sender,
            webhookUrl = "https://", titleTemplate = " {correspondent} {date} ", filterSources = listOf("email"),
            setCustomFields = listOf(NativeWorkflowFieldValue(field, " 12.50 "), NativeWorkflowFieldValue(flag, "false", true)),
            shareWith = listOf(NativeWorkflowShare("person", 3, "view")))
        val body = nativeWorkflowRequest(draft(flow), kinds).body!!
        assertEquals("Bills", body.getString("name"))
        assertEquals("", body.getString("webhook_url"))
        assertEquals("{correspondent} {date}", body.getString("title_template"))
        assertEquals(1, body.getJSONArray("add_tag_ids").length())
        assertEquals(sender, body.getString("set_correspondent_id"))
        assertTrue(body.isNull("set_document_type_id"))
        assertTrue(body.isNull("filter_tag_id"))
        assertTrue(body.isNull("set_storage_path_id"))
        assertEquals("12.50", body.getJSONArray("set_custom_fields").getJSONObject(0).getString("value"))
        assertEquals(false, body.getJSONArray("set_custom_fields").getJSONObject(1).get("value"))
        assertEquals("person", body.getJSONArray("share_with").getJSONObject(0).getString("kind"))
        assertEquals(3, body.getJSONArray("share_with").getJSONObject(0).getInt("id"))
        assertFalse(body.has("pdf_passwords"))
        assertFalse(body.has("pdf_password_count"))
        assertFalse(body.getBoolean("email_attach"))
    }

    @Test fun pdfPasswordsAreWriteOnly() {
        val added = NativeWorkflow(id = "w", name = "Unlock", pdfPasswordCount = 2)
        // Nothing typed: saved passwords are left alone.
        assertFalse(nativeWorkflowRequest(draft(added), kinds).body!!.has("pdf_passwords"))
        // Typed passwords replace them; empty lines are dropped.
        val typed = nativeWorkflowRequest(draft(added, passwords = "one\n\ntwo\r\n"), kinds).body!!.getJSONArray("pdf_passwords")
        assertEquals(listOf("one", "two"), (0 until typed.length()).map { typed.getString(it) })
        // Forget clears them.
        assertEquals(0, nativeWorkflowRequest(draft(added, passwords = "x", clear = true), kinds).body!!.getJSONArray("pdf_passwords").length())
        // Another trigger clears saved ones, and refuses typed ones.
        val scheduled = added.copy(trigger = "scheduled")
        assertEquals(0, nativeWorkflowRequest(draft(scheduled), kinds).body!!.getJSONArray("pdf_passwords").length())
        assertEquals(NativeAutomationProblem.PASSWORDS_TRIGGER, nativeWorkflowRequest(draft(scheduled, passwords = "x"), kinds).problem)
        assertFalse(nativeWorkflowRequest(draft(scheduled.copy(pdfPasswordCount = 0)), kinds).body!!.has("pdf_passwords"))
        assertEquals(NativeAutomationProblem.PASSWORDS, nativeWorkflowRequest(draft(added, passwords = "a".repeat(201)), kinds).problem)
        // The draft never holds a saved password, only the count.
        assertEquals("", NativeWorkflowDraft.from(added).pdfPasswordsText)
    }

    @Test fun workflowValidationMatchesTheServer() {
        val ok = NativeWorkflow(id = "", name = "Ok")
        fun problem(flow: NativeWorkflow, days: String = "30", order: String = "0") = nativeWorkflowRequest(draft(flow, days, order), kinds).problem
        assertNull(problem(ok))
        assertEquals(NativeAutomationProblem.NAME, problem(ok.copy(name = "  ")))
        assertEquals(NativeAutomationProblem.NAME, problem(ok.copy(name = "x".repeat(101))))
        assertEquals(NativeAutomationProblem.DAYS, problem(ok.copy(trigger = "scheduled"), days = "4000"))
        assertEquals(NativeAutomationProblem.DAYS, problem(ok.copy(trigger = "scheduled"), days = ""))
        assertNull(problem(ok.copy(trigger = "scheduled"), days = "-3650"))
        assertNull(problem(ok, days = ""))
        assertEquals(NativeAutomationProblem.ORDER, problem(ok, order = "10001"))
        assertEquals(NativeAutomationProblem.ORDER, problem(ok, order = ""))
        assertEquals(NativeAutomationProblem.CHOICE, problem(ok.copy(filterSources = listOf("fax"))))
        assertEquals(NativeAutomationProblem.TEXT_LONG, problem(ok.copy(addNote = "x".repeat(2001))))
        assertEquals(NativeAutomationProblem.TITLE_PLACEHOLDER, problem(ok.copy(titleTemplate = "{nope}")))
        assertEquals(NativeAutomationProblem.TITLE, problem(ok.copy(titleTemplate = "a\tb")))
        assertNull(problem(ok.copy(titleTemplate = "{original_filename} {added_day}")))
        assertEquals(NativeAutomationProblem.WEBHOOK, problem(ok.copy(webhookUrl = "ftp://example.com")))
        assertEquals(NativeAutomationProblem.WEBHOOK, problem(ok.copy(webhookUrl = "https://user:pw@example.com/hook")))
        assertNull(problem(ok.copy(webhookUrl = "http://192.168.1.5:8080/hook")))
        assertEquals(NativeAutomationProblem.EMAIL, problem(ok.copy(emailTo = "a@example.com, nope")))
        assertNull(problem(ok.copy(emailTo = "a@example.com, b@example.org")))
        assertEquals(NativeAutomationProblem.FIELD_VALUE, problem(ok.copy(setCustomFields = listOf(NativeWorkflowFieldValue(field, "twelve")))))
        assertEquals(NativeAutomationProblem.FIELD_VALUE, problem(ok.copy(setCustomFields = listOf(NativeWorkflowFieldValue(field, "1.1234567")))))
        assertEquals(NativeAutomationProblem.TOO_MANY_SHARES, problem(ok.copy(shareWith = (1..21).map { NativeWorkflowShare("person", it, "view") })))
    }

    @Test fun fieldValuesFollowNormalizeValue() {
        assertTrue(nativeFieldValueValid("date", NativeWorkflowFieldValue(field, "2026-02-28")))
        assertFalse(nativeFieldValueValid("date", NativeWorkflowFieldValue(field, "2026-02-30")))
        assertFalse(nativeFieldValueValid("text", NativeWorkflowFieldValue(field, "   ")))
        assertTrue(nativeFieldValueValid("number", NativeWorkflowFieldValue(field, "-12.500000")))
        assertTrue(nativeFieldValueValid("boolean", NativeWorkflowFieldValue(field, "false", true)))
    }

    @Test fun recipesStartLikeThePwa() {
        val reminder = nativeWorkflowRecipe(NativeWorkflowRecipe.REMINDER, "Review", "Look again")
        assertEquals("scheduled", reminder.flow.trigger)
        assertEquals("document_date", reminder.flow.scheduleField)
        assertTrue(reminder.flow.setNeedsAction)
        assertEquals("Look again", reminder.flow.actionNote)
        assertEquals("https://", nativeWorkflowRecipe(NativeWorkflowRecipe.NOTIFY, "N").flow.webhookUrl)
        assertEquals("{correspondent} {document_type} {date}", nativeWorkflowRecipe(NativeWorkflowRecipe.TITLE, "T").flow.titleTemplate)
        assertFalse(nativeWorkflowRecipe(NativeWorkflowRecipe.TAG, "T").editing)
    }

    @Test fun paths() {
        assertEquals("/api/workflows/abc", nativeWorkflowPath("abc"))
        assertEquals("/api/workflows/abc/run", nativeWorkflowRunPath("abc"))
        assertEquals("/api/mail/accounts/a", nativeMailAccountPath("a"))
        assertEquals("/api/mail/rules/r", nativeMailRulePath("r"))
        assertEquals("/api/mail/oauth/gmail/start", nativeMailOAuthStartPath("gmail"))
        assertTrue(runCatching { nativeMailOAuthStartPath("../x") }.isFailure)
    }

    // ---- Summaries ----

    @Test fun summaryReadsLikeASentence() {
        val flow = NativeWorkflow(id = "w", name = "Bills", filterText = "bolletta", filterSources = listOf("email", "folder"),
            addTagIds = listOf(tag), setCorrespondentId = sender, setStoragePathId = path,
            setCustomFields = listOf(NativeWorkflowFieldValue(field, "12.50"), NativeWorkflowFieldValue(flag, "true", true)),
            shareWith = listOf(NativeWorkflowShare("group", 7, "edit")), emailTo = "me@example.com", pdfPasswordCount = 1)
        assertEquals("When a document is added, if it came from email or a mounted folder and it mentions “bolletta”: " +
            "add Bills, set sender ACME Energy, set storage path By year, set Amount to 12.50, set Paid to Yes, " +
            "share with Family (can edit), email me@example.com, unlock PDFs with 1 saved password.", english.workflow(flow, names))
    }

    @Test fun scheduledSummaryCountsDaysBeforeOrAfter() {
        val flow = NativeWorkflow(id = "w", name = "R", trigger = "scheduled", scheduleField = "document_date", scheduleDays = 30,
            setNeedsAction = true)
        assertEquals("30 days after the document date: mark as needing action.", english.workflow(flow, names))
        assertEquals("1 day before the follow-up due date: nothing yet.",
            english.workflow(NativeWorkflow(id = "w", name = "R", trigger = "scheduled", scheduleField = "action_due_date", scheduleDays = -1), names))
        assertEquals("3 giorni prima della data del documento: segna come da fare.",
            italian.workflow(flow.copy(scheduleDays = -3), names))
    }

    @Test fun summaryMarksMissingNamesAndIgnoresPlaceholderWebhook() {
        val flow = NativeWorkflow(id = "w", name = "X", trigger = "updated", filterTagId = "gone", webhookUrl = "https://")
        assertEquals("When I change a document, if it is tagged …: nothing yet.", english.workflow(flow, names))
        assertEquals("When I change a document, if it is tagged …: call a webhook.",
            english.workflow(flow.copy(webhookUrl = "https://hooks.example.com/x"), names))
        assertEquals("Quando modifico un documento, se ha l’etichetta …: ancora niente.", italian.workflow(flow, names))
    }

    @Test fun livePreviewUsesTypedNumbersAndPasswords() {
        val d = draft(NativeWorkflow(id = "", name = "P", trigger = "scheduled"), days = "-5", passwords = "a\nb")
        assertEquals(-5, d.preview().scheduleDays)
        assertEquals(2, d.preview().pdfPasswordCount)
        assertEquals(0, d.copy(clearPdfPasswords = true).preview().pdfPasswordCount)
    }

    // ---- Mail parsing ----

    @Test fun parsesMailOverviewWithoutSecrets() {
        val json = JSONObject()
            .put("accounts", JSONArray().put(JSONObject().put("id", account).put("name", "Home").put("host", "imap.example.com").put("port", 993)
                .put("security", "ssl").put("username", "me@example.com").put("auth", "password").put("has_secret", true)
                .put("secret", "should-never-be-read").put("enabled", true).put("checking", false)
                .put("last_checked_at", JSONObject.NULL).put("last_error", "").put("last_imported", 0)))
            .put("rules", JSONArray().put(JSONObject().put("id", "r1").put("account_id", account).put("name", "Bills").put("folder", "INBOX")
                .put("consume", "both").put("after", "move").put("move_to", "Done").put("max_age_days", 30).put("tag_ids", JSONArray().put(tag))
                .put("correspondent_id", JSONObject.NULL)))
            .put("recent", JSONArray().put(JSONObject().put("id", 5).put("rule", "Bills").put("account", "Home").put("subject", "Invoice")
                .put("sender", "").put("status", "failed").put("detail", "Too large").put("documents", 0).put("processed_at", "2026-12-09T08:00:00+00:00")))
            .put("oauth_providers", JSONArray().put(JSONObject().put("id", "gmail").put("label", "Gmail"))
                .put(JSONObject().put("id", "bad id!").put("label", "x")))
        val overview = NativeMailOverview.fromJson(json)
        val parsed = overview.accounts.single()
        assertEquals("", parsed.lastCheckedAt)
        assertFalse(parsed.toString().contains("should-never-be-read"))
        assertEquals("move", overview.rules.single().after)
        assertEquals("", overview.rules.single().correspondentId)
        assertTrue(overview.recent.single().failed)
        assertEquals(listOf(NativeOAuthProvider("gmail", "Gmail")), overview.oauthProviders)
        val draft = NativeMailAccountDraft.from(parsed)
        assertEquals("", draft.password)
        assertTrue(draft.editing)
    }

    @Test fun testResultAndWaiting() {
        val ok = NativeMailTestResult.fromJson(JSONObject().put("ok", true).put("folders", JSONArray().put("INBOX").put("Bills")))
        assertTrue(ok.ok)
        assertEquals(listOf("INBOX", "Bills"), ok.folders)
        val bad = NativeMailTestResult.fromJson(JSONObject().put("ok", false).put("error", "Login failed"))
        assertEquals("Login failed", bad.error)
        val idle = NativeMailAccount(account, "Home", "h", 993, "ssl", "u", "password", "", true, false, "2026-12-09T08:00", "", 0)
        assertEquals(mapOf(account to "2026-12-09T08:00"), nativeMailStillWaiting(mapOf(account to "2026-12-09T08:00"), listOf(idle)))
        assertTrue(nativeMailStillWaiting(mapOf(account to ""), listOf(idle)).isEmpty())
        assertEquals(1, nativeMailStillWaiting(mapOf(account to "x"), listOf(idle.copy(checking = true))).size)
        assertTrue(nativeMailStillWaiting(mapOf("gone" to ""), listOf(idle)).isEmpty())
    }

    @Test fun oauthOnlyOpensHttpsPages() {
        assertTrue(nativeOAuthUrlSafe("https://accounts.google.com/o/oauth2/v2/auth?x=1"))
        assertFalse(nativeOAuthUrlSafe("http://accounts.google.com/"))
        assertFalse(nativeOAuthUrlSafe("javascript:alert(1)"))
        assertFalse(nativeOAuthUrlSafe(""))
    }

    // ---- Mail requests ----

    @Test fun mailboxPasswordIsSentOnlyWhenTyped() {
        val create = NativeMailAccountDraft(name = " Home ", host = "imap.example.com", portText = "993", username = " me ", password = "secret")
        val body = nativeMailAccountRequest(create).body!!
        assertEquals("Home", body.getString("name"))
        assertEquals(993, body.getInt("port"))
        assertEquals("me", body.getString("username"))
        assertEquals("secret", body.getString("password"))
        assertEquals(NativeAutomationProblem.PASSWORD_REQUIRED, nativeMailAccountRequest(create.copy(password = "")).problem)
        val edit = nativeMailAccountRequest(create.copy(id = account, password = "")).body!!
        assertFalse(edit.has("password"))
    }

    @Test fun mailboxValidationMatchesTheServer() {
        val ok = NativeMailAccountDraft(name = "Home", host = "imap.example.com", username = "me", password = "p")
        assertNull(nativeMailAccountRequest(ok).problem)
        assertEquals(NativeAutomationProblem.NAME, nativeMailAccountRequest(ok.copy(name = "")).problem)
        assertEquals(NativeAutomationProblem.HOST, nativeMailAccountRequest(ok.copy(host = "imap example.com")).problem)
        assertEquals(NativeAutomationProblem.HOST, nativeMailAccountRequest(ok.copy(host = "-imap.example.com")).problem)
        assertEquals(NativeAutomationProblem.PORT, nativeMailAccountRequest(ok.copy(portText = "70000")).problem)
        assertEquals(NativeAutomationProblem.PORT, nativeMailAccountRequest(ok.copy(portText = "")).problem)
        assertEquals(NativeAutomationProblem.SECURITY, nativeMailAccountRequest(ok.copy(security = "tls13")).problem)
        assertEquals(NativeAutomationProblem.USERNAME, nativeMailAccountRequest(ok.copy(username = " ")).problem)
        assertEquals(NativeAutomationProblem.PASSWORD_LONG, nativeMailAccountRequest(ok.copy(password = "x".repeat(501))).problem)
        assertEquals(143, NativeMailChoices.defaultPort("starttls"))
        assertEquals(993, NativeMailChoices.defaultPort("ssl"))
    }

    @Test fun ruleBodyAndValidation() {
        val rule = NativeMailRule(accountId = account, name = " Bills ", folder = " INBOX ", filterFrom = " @acme.it ", after = "move",
            moveTo = "Archive/Bills", tagIds = listOf(tag, tag))
        val ids = setOf(account)
        val body = nativeMailRuleRequest(NativeMailRuleDraft(rule, "2", "60"), ids).body!!
        assertEquals("Bills", body.getString("name"))
        assertEquals("INBOX", body.getString("folder"))
        assertEquals("@acme.it", body.getString("filter_from"))
        assertEquals(60, body.getInt("max_age_days"))
        assertEquals(2, body.getInt("order"))
        assertEquals(1, body.getJSONArray("tag_ids").length())
        assertTrue(body.isNull("correspondent_id"))
        fun problem(r: NativeMailRule, order: String = "0", age: String = "30") = nativeMailRuleRequest(NativeMailRuleDraft(r, order, age), ids).problem
        assertEquals(NativeAutomationProblem.MAILBOX, problem(rule.copy(accountId = "")))
        assertEquals(NativeAutomationProblem.MAILBOX, problem(rule.copy(accountId = "other")))
        assertEquals(NativeAutomationProblem.FOLDER, problem(rule.copy(folder = "Posta in arrivo è")))
        assertEquals(NativeAutomationProblem.MOVE_TO, problem(rule.copy(moveTo = "")))
        assertNull(problem(rule.copy(after = "flag", moveTo = "")))
        assertEquals(NativeAutomationProblem.MAX_AGE, problem(rule, age = "0"))
        assertEquals(NativeAutomationProblem.ORDER, problem(rule, order = "99999"))
        assertEquals(NativeAutomationProblem.TEXT_LONG, problem(rule.copy(filterSubject = "x".repeat(201))))
    }

    @Test fun mailSummaries() {
        val rule = NativeMailRule(id = "r", accountId = account, name = "Bills", folder = "INBOX", filterFrom = "@acme.it", filterAttachment = "*.pdf",
            consume = "both", after = "move", moveTo = "Done", maxAgeDays = 30)
        assertEquals("Home · INBOX · last 30 days", english.ruleScope(rule, "Home"))
        assertEquals("from “@acme.it” · files “*.pdf”", english.ruleFilters(rule))
        assertEquals("All messages with attachments", english.ruleFilters(rule.copy(filterFrom = "", filterAttachment = "")))
        assertEquals("Imports the email and attachments · then: move to a folder “Done”", english.ruleImports(rule))
        assertEquals("Importa gli allegati · poi: segna come letto", italian.ruleImports(rule.copy(consume = "attachments", after = "mark_read")))
        val box = NativeMailAccount(account, "Home", "imap.example.com", 993, "ssl", "me@example.com", "password", "", true, false,
            "2026-12-09T08:00:00+00:00", "", 2)
        assertEquals("me@example.com · imap.example.com:993", english.accountLine(box))
        assertEquals("me@gmail.com · Signed in with Google", english.accountLine(box.copy(username = "me@gmail.com", auth = "oauth", oauthProvider = "gmail")))
        assertEquals("Checked 2026-12-09 08:00 · 2 new", english.accountStatus(box, false, ::nativeShortTime))
        assertEquals("Checking now…", english.accountStatus(box, true, ::nativeShortTime))
        assertEquals("Login failed", english.accountStatus(box.copy(lastError = "Login failed"), false, ::nativeShortTime))
        assertEquals("Not checked yet", english.accountStatus(box.copy(lastCheckedAt = ""), false, ::nativeShortTime))
        val processed = NativeProcessedMail(1, "Bills", "Home", "Invoice", "", "imported", "", 3, "")
        assertEquals("3 documents added", english.processedResult(processed))
        assertEquals("Nothing to import", english.processedResult(processed.copy(status = "no_match")))
        assertEquals("Too large", english.processedResult(processed.copy(status = "failed", detail = "Too large")))
    }

    // ---- Errors ----

    @Test fun tokenRefusalBecomesSignInDirectly() {
        val refused = NativeApiException("API tokens cannot send documents out of Ripiano", 403)
        assertEquals("direct", nativeAutomationError(refused, usingToken = true, "fallback", "direct", "forbidden"))
        assertEquals("API tokens cannot send documents out of Ripiano", nativeAutomationError(refused, usingToken = false, "fallback", "direct", "forbidden"))
        assertEquals("Order must be 0–10000", nativeAutomationError(NativeApiException("Order must be 0–10000", 400), true, "fallback", "direct", "forbidden"))
        assertEquals("fallback", nativeAutomationError(IllegalStateException(), true, "fallback", "direct", "forbidden"))
        assertNotNull(nativeWholeNumber("-12"))
        assertNull(nativeWholeNumber("1e3"))
    }
}
