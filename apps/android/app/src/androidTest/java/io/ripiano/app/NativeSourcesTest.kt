package io.ripiano.app

import android.content.res.Configuration
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.OffsetDateTime
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class NativeSourcesTest {
    private val id = "11111111-1111-1111-1111-111111111111"
    private val tag = "22222222-2222-2222-2222-222222222222"
    private val token = "123456789:" + "A".repeat(35)

    private fun text(locale: Locale): NativeSourcesText {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val configuration = Configuration(context.resources.configuration).apply { setLocale(locale) }
        return NativeSourcesText(context.createConfigurationContext(configuration).resources)
    }

    private fun s3Draft() = NativeSourceDraft(name = " Scanner ", kind = "s3", endpoint = "https://s3.example.com/", bucket = "scans",
        username = "key", secret = "secret", path = "/inbox/", processedPath = "processed/")

    // ---- Sources: parsing ----

    @Test
    fun sourceParsesStatusChatsAndCloudConnection() {
        val json = JSONObject().put("id", id).put("name", "Drive").put("kind", "gdrive").put("connected", false).put("enabled", true)
            .put("path", "Scans").put("tag_ids", JSONArray().put(tag)).put("correspondent_id", JSONObject.NULL)
            .put("allowed_chats", JSONArray().put(JSONObject().put("id", -1001234567890L).put("name", "Family")))
            .put("status", JSONObject().put("running", false).put("last_checked_at", "2026-12-01T10:00:00+00:00")
                .put("last_error", "").put("last_imported", 2).put("total_imported", 9))
        val source = NativeSource.fromJson(json)!!
        assertTrue(source.cloud)
        assertEquals(false, source.connected)
        assertEquals(-1001234567890L, source.allowedChats.single().id)
        assertEquals(listOf(tag), source.tagIds)
        assertEquals("", source.correspondentId)
        assertEquals(9, source.status.totalImported)
        assertEquals(NativeSourceState.NOT_CONNECTED, nativeSourceState(source))
        assertEquals(NativeSourceState.CHECKED, nativeSourceState(source.copy(connected = true)))
        assertEquals(NativeSourceState.PROBLEM, nativeSourceState(source.copy(connected = true,
            status = source.status.copy(lastError = "Access denied"))))
        assertEquals(NativeSourceState.CHECKING, nativeSourceState(source.copy(connected = null, status = source.status.copy(running = true))))
        assertNull(NativeSource.fromJson(JSONObject().put("name", "no id")))
        val list = NativeSources.fromJson(JSONObject().put("sources", JSONArray().put(json)))
        assertEquals(NativeSourceChoices.FILE_TYPES, list.fileTypes)
        assertNull(NativeSource.fromJson(JSONObject().put("id", id).put("kind", "s3").put("connected", JSONObject.NULL))!!.connected)
    }

    // ---- Sources: requests ----

    @Test
    fun s3SourceBodyMatchesThePwa() {
        val request = nativeSourceRequest(s3Draft().copy(tagIds = listOf(tag, tag), fileTypes = listOf("pdf", "image")), owner = false)
        val body = request.body!!
        assertNull(request.problem)
        assertEquals("Scanner", body.getString("name"))
        assertEquals("https://s3.example.com", body.getString("endpoint"))
        assertEquals("inbox/", body.getString("path"))
        assertEquals("secret", body.getString("secret"))
        assertEquals(25, body.getInt("max_size_mb"))
        assertEquals(15, body.getInt("poll_minutes"))
        assertEquals(30, body.getInt("retention_days"))
        assertTrue(body.isNull("modified_after"))
        assertTrue(body.isNull("correspondent_id"))
        assertTrue(body.isNull("document_type_id"))
        assertEquals(1, body.getJSONArray("tag_ids").length())
        assertEquals("image", body.getJSONArray("file_types").getString(0))
    }

    @Test
    fun sourceChecksMirrorTheServer() {
        assertEquals(NativeSourceProblem.NAME, nativeSourceRequest(s3Draft().copy(name = " "), false).problem)
        assertEquals(NativeSourceProblem.BUCKET, nativeSourceRequest(s3Draft().copy(bucket = ""), false).problem)
        assertEquals(NativeSourceProblem.ENDPOINT, nativeSourceRequest(s3Draft().copy(endpoint = ""), false).problem)
        assertEquals(NativeSourceProblem.USERNAME, nativeSourceRequest(s3Draft().copy(username = ""), false).problem)
        assertEquals(NativeSourceProblem.SECRET, nativeSourceRequest(s3Draft().copy(secret = ""), false).problem)
        assertEquals(NativeSourceProblem.DATE, nativeSourceRequest(s3Draft().copy(modifiedAfter = "31/01/2026"), false).problem)
        assertEquals("2026-01-31", nativeSourceRequest(s3Draft().copy(modifiedAfter = "2026-01-31"), false).body!!.getString("modified_after"))
        assertEquals(NativeSourceProblem.MAX_SIZE, nativeSourceRequest(s3Draft().copy(maxSizeText = "26"), false).problem)
        assertEquals(NativeSourceProblem.PROCESSED_INSIDE,
            nativeSourceRequest(s3Draft().copy(path = "processed/old"), false).problem)
        assertEquals(NativeSourceProblem.PROCESSED, nativeSourceRequest(s3Draft().copy(processedPath = " "), false).problem)
        assertNull(nativeSourceRequest(s3Draft().copy(processedPath = " ", after = "keep"), false).problem)
        assertEquals(NativeSourceProblem.RETENTION, nativeSourceRequest(s3Draft().copy(retentionText = "4000"), false).problem)
        assertEquals(NativeSourceProblem.POLL, nativeSourceRequest(s3Draft().copy(pollText = "1"), false).problem)
        assertEquals(NativeSourceProblem.TOO_MANY_TAGS, nativeSourceRequest(s3Draft().copy(tagIds = (1..21).map { "t$it" }), false).problem)
    }

    @Test
    fun savedSecretsAreWriteOnly() {
        val editing = s3Draft().copy(id = id, hasSecret = true, secret = "")
        val body = nativeSourceRequest(editing, false).body!!
        assertFalse(body.has("secret"))
        // Cloud drives sign in with Connect account: a typed secret is never sent.
        val cloud = nativeSourceRequest(NativeSourceDraft(name = "Drive", kind = "gdrive", secret = "x"), false).body!!
        assertFalse(cloud.has("secret"))
    }

    @Test
    fun folderAndTelegramRules() {
        val folder = NativeSourceDraft(name = "Scanner", kind = "folder", pollText = "1")
        assertEquals(NativeSourceProblem.FOLDER_OWNER, nativeSourceRequest(folder, owner = false).problem)
        assertNull(nativeSourceRequest(folder, owner = true).problem)
        assertNull(nativeSourceRequest(folder.copy(builtin = true), owner = false).problem)
        val telegram = NativeSourceDraft(name = "Bot", kind = "telegram", secret = "not-a-token")
        assertEquals(NativeSourceProblem.BOT_TOKEN, nativeSourceRequest(telegram, false).problem)
        assertEquals(NativeSourceProblem.BOT_TOKEN, nativeSourceRequest(telegram.copy(secret = ""), false).problem)
        val body = nativeSourceRequest(telegram.copy(secret = " $token ", maxSizeText = "20", replyLanguage = "it"), false).body!!
        assertEquals(token, body.getString("secret"))
        assertEquals("keep", body.getString("after"))
        assertFalse(body.getBoolean("recursive"))
        assertEquals("it", body.getString("reply_language"))
        assertEquals(NativeSourceProblem.MAX_SIZE, nativeSourceRequest(telegram.copy(secret = token, maxSizeText = "21"), false).problem)
    }

    @Test
    fun kindChangeFollowsThePwa() {
        val telegram = NativeSourceDraft(maxSizeText = "25", after = "move").withKind("telegram")
        assertEquals("20", telegram.maxSizeText)
        assertEquals("keep", telegram.after)
        assertEquals("move", telegram.withKind("s3").after)
        assertEquals("delete", NativeSourceDraft(after = "delete").withKind("webdav").after)
        val source = NativeSource.fromJson(JSONObject().put("id", id).put("name", "Bot").put("kind", "telegram").put("max_size_mb", 25)
            .put("has_secret", true))!!
        val draft = NativeSourceDraft.from(source)
        assertEquals("20", draft.maxSizeText)
        assertTrue(draft.hasSecret)
        assertEquals("", draft.secret)
        assertTrue(draft.editing)
    }

    @Test
    fun previewChatsAppsAndPaths() {
        val preview = NativeSourcePreview.fromJson(JSONObject().put("ok", true)
            .put("matching", JSONArray().put(JSONObject().put("path", "inbox/a.pdf").put("size", 3 * 1024 * 1024 / 2).put("modified", "")))
            .put("skipped", JSONObject().put("too large", 2).put("unsupported", 0)).put("already_imported", 4))
        assertEquals("inbox/a.pdf", preview.matching.single().path)
        assertEquals(mapOf("too large" to 2), preview.skipped)
        assertNull(preview.bot)
        assertEquals("ripiano_bot", NativeSourcePreview.fromJson(JSONObject().put("ok", true).put("bot", "ripiano_bot")).bot)
        assertEquals("1.5 MB", nativeSourceSize(3L * 1024 * 1024 / 2))
        assertEquals("1 KB", nativeSourceSize(10))
        assertEquals("200 KB", nativeSourceSize(200L * 1024))
        assertEquals(5L, nativeSourceChatBody(NativeSourceChat(5, "Anna"), allow = true).getLong("allow"))
        assertEquals(5L, nativeSourceChatBody(NativeSourceChat(5, "Anna"), allow = false).getLong("remove"))
        assertEquals("/api/sources/$id/preview", nativeSourceActionPath(id, "preview"))
        assertEquals("/api/sources/a%2Fb", nativeSourcePath("a/b"))
    }

    @Test
    fun signInAppSecretIsWriteOnly() {
        val apps = NativeSourceApps.fromJson(JSONObject().put("redirect_uri", "https://r.example/api/sources/oauth/callback")
            .put("providers", JSONArray().put(JSONObject().put("provider", "gdrive").put("label", "Google Drive")
                .put("console", "https://console.cloud.google.com").put("client_id", "").put("configured", false))))
        val app = apps.providers.single()
        assertEquals(NativeSourceProblem.CLIENT_SECRET, nativeSourceAppRequest(app, "abc", "").problem)
        assertEquals("s3cret", nativeSourceAppRequest(app, " abc ", "s3cret").body!!.getString("client_secret"))
        val saved = app.copy(clientId = "abc", configured = true)
        assertFalse(nativeSourceAppRequest(saved, "abc2", "").body!!.has("client_secret"))
        val remove = nativeSourceAppRequest(saved, " ", "").body!!
        assertEquals("", remove.getString("client_id"))
        assertFalse(remove.has("client_secret"))
    }

    // ---- Agents ----

    private fun grant(revoked: String = "", expires: String = "2099-01-01T00:00:00+00:00") = JSONObject().put("id", id).put("name", "Classifier")
        .put("scopes", JSONArray().put("documents:search").put("documents:text")).put("filter_tag_id", JSONObject.NULL)
        .put("filter_tag_name", JSONObject.NULL).put("expires_at", expires).put("revoked_at", if (revoked.isEmpty()) JSONObject.NULL else revoked)
        .put("revoked_reason", JSONObject.NULL).put("last_used_at", JSONObject.NULL).put("created_at", "2026-12-01T10:00:00+00:00")

    @Test
    fun agentsSplitActiveAndInactive() {
        val now = OffsetDateTime.parse("2026-12-09T12:00:00+00:00")
        val agents = NativeAgents.fromJson(JSONObject().put("scopes", JSONObject().put("documents:search", "Find").put("documents:new", "New"))
            .put("grants", JSONArray().put(grant()).put(grant(revoked = "2026-12-02T00:00:00+00:00"))
                .put(grant(expires = "2026-12-08T00:00:00.123456+00:00"))))
        assertEquals(1, agents.active(now).size)
        assertEquals(2, agents.inactive(now).size)
        assertEquals("", agents.grants.first().filterTagName)
        assertEquals(listOf("documents:search", "documents:text", "documents:tag", "documents:filing", "documents:new"),
            nativeAgentScopeChoices(agents.scopes))
        val events = NativeAgentEvent.list(JSONObject().put("events", JSONArray()
            .put(JSONObject().put("agent", "A").put("action", "list_tags").put("outcome", "ok").put("at", "2026-12-01T10:00:00+00:00"))
            .put(JSONObject().put("agent", "A").put("action", "search_documents").put("outcome", "denied").put("at", "2026-12-03T10:00:00+00:00")
                .put("document_title", JSONObject.NULL))))
        assertEquals("search_documents", events.first().action)
        assertEquals("", events.first().documentTitle)
    }

    @Test
    fun agentCreateChecksAndBody() {
        val known = NativeAgentChoices.SCOPES
        fun request(name: String = "Classifier", scopes: List<String> = listOf("documents:search"), days: String = "30",
                    password: String = "pw", active: List<String> = emptyList()) =
            nativeAgentRequest(name, scopes, "", days, password, known, active)
        assertEquals(NativeSourceProblem.NAME, request(name = " ").problem)
        assertEquals(NativeSourceProblem.NAME_TAKEN, request(active = listOf("classifier")).problem)
        assertEquals(NativeSourceProblem.SCOPES, request(scopes = emptyList()).problem)
        assertEquals(NativeSourceProblem.SCOPES, request(scopes = listOf("documents:search", "documents:search")).problem)
        assertEquals(NativeSourceProblem.SCOPES, request(scopes = listOf("documents:delete")).problem)
        assertEquals(NativeSourceProblem.DAYS, request(days = "366").problem)
        assertEquals(NativeSourceProblem.DAYS, request(days = "x").problem)
        assertEquals(NativeSourceProblem.PASSWORD, request(password = "").problem)
        val body = nativeAgentRequest(" Classifier ", listOf("documents:search", "documents:text"), tag, "7", "pw", known, emptyList()).body!!
        assertEquals("Classifier", body.getString("name"))
        assertEquals(2, body.getJSONArray("scopes").length())
        assertEquals(tag, body.getString("filter_tag_id"))
        assertEquals(7, body.getInt("expires_in_days"))
        assertEquals("pw", body.getString("password"))
        assertTrue(request().body!!.isNull("filter_tag_id"))
        assertEquals("/api/agents/$id?forget=1", nativeAgentForgetPath(id))
        assertEquals(NativeSourceProblem.PASSWORD, nativeAgentForgetBody("").problem)
        assertEquals("pw", nativeAgentForgetBody("pw").body!!.getString("password"))
        assertEquals("https://r.example/mcp", nativeMcpUrl("https://r.example/"))
    }

    // ---- Search by meaning ----

    @Test
    fun semanticStatusAndChecks() {
        val status = NativeSemanticStatus.fromJson(JSONObject().put("mode", "ollama").put("ollama_url", "http://10.0.0.2:11434")
            .put("model_name", "").put("keep_loaded", false).put("effective_model", "nomic-embed-text")
            .put("defaults", JSONObject().put("ollama", "nomic-embed-text").put("nas", "small"))
            .put("database_supported", true).put("storage_ready", true)
            .put("documents", JSONObject().put("total", 10).put("waiting", 3).put("indexed", 7)).put("last_error", "").put("last_error_at", JSONObject.NULL))
        assertEquals(7, status.indexed)
        assertEquals(3, status.waiting)
        assertEquals("nomic-embed-text", status.defaultOllama)
        val off = NativeSemanticStatus.fromJson(JSONObject().put("mode", "off").put("documents", JSONObject().put("total", 4)
            .put("waiting", JSONObject.NULL).put("indexed", JSONObject.NULL)))
        assertNull(off.indexed)
        assertTrue(nativeOllamaUrlOk("http://192.168.1.30:11434/"))
        assertTrue(nativeOllamaUrlOk(""))
        assertFalse(nativeOllamaUrlOk("ftp://host"))
        assertFalse(nativeOllamaUrlOk("http://user:pw@host:11434"))
        assertFalse(nativeOllamaUrlOk("http://host:11434/api"))
        assertEquals(NativeSourceProblem.OLLAMA_URL, nativeSemanticRequest(NativeSemanticDraft(mode = "ollama", url = "")).problem)
        assertEquals(NativeSourceProblem.MODEL, nativeSemanticRequest(NativeSemanticDraft(mode = "nas", model = "m".repeat(201))).problem)
        val body = nativeSemanticRequest(NativeSemanticDraft.from(status).copy(url = "http://10.0.0.2:11434/", keep = true)).body!!
        assertEquals("http://10.0.0.2:11434", body.getString("ollama_url"))
        assertTrue(body.getBoolean("keep_loaded"))
        assertEquals("ollama", body.getString("mode"))
    }

    // ---- Learned suggestions ----

    @Test
    fun learnedModelStates() {
        val model = NativeFilingModel.fromJson(JSONObject().put("status", "ready").put("trained_at", "2026-12-01T03:00:00+00:00")
            .put("examples", 40).put("threshold", 0.6).put("auto_apply", false).put("auto_threshold", 0.9).put("auto_min_precision", 0.95)
            .put("auto_min_tested", 20).put("error", "")
            .put("metrics", JSONObject()
                .put("correspondents", JSONObject().put("examples", 30).put("ready", true).put("precision", 0.9).put("coverage", 0.5)
                    .put("auto_precision", 0.97).put("auto_tested_suggestions", 25))
                .put("document_types", JSONObject().put("examples", 30).put("ready", true).put("precision", JSONObject.NULL).put("coverage", 0))
                .put("tags", JSONObject().put("examples", 2).put("ready", false))))
        assertFalse(model.running)
        assertEquals(NativeLearnedState.LEARNED, nativeLearnedState(model.metrics["correspondents"]))
        assertEquals(NativeLearnedState.NOT_CONFIDENT, nativeLearnedState(model.metrics["document_types"]))
        assertEquals(NativeLearnedState.NEEDS_EXAMPLES, nativeLearnedState(model.metrics["tags"]))
        assertEquals(NativeLearnedState.NOT_LEARNED, nativeLearnedState(null))
        assertEquals(NativeAutoReadiness.READY to 0, nativeAutoReadiness(model.metrics["correspondents"], 0.95, 20))
        assertEquals(NativeAutoReadiness.NEED_TESTS to 5, nativeAutoReadiness(model.metrics["correspondents"], 0.95, 30))
        assertEquals(NativeAutoReadiness.NEED_QUALITY to 0, nativeAutoReadiness(model.metrics["correspondents"], 0.99, 20))
        assertEquals(NativeAutoReadiness.NEED_RELEARN to 0, nativeAutoReadiness(model.metrics["document_types"], 0.95, 20))
        assertEquals(NativeAutoReadiness.NEED_EXAMPLES to 0, nativeAutoReadiness(model.metrics["tags"], 0.95, 20))
        assertTrue(NativeFilingModel.fromJson(JSONObject().put("status", "queued")).running)
        assertTrue(nativeAutoApplyBody(true).getBoolean("auto_apply"))
        assertEquals(setOf("auto_apply"), nativeAutoApplyBody(false).keys().asSequence().toSet())
        assertEquals(90, nativePercent(0.9))
    }

    // ---- Email one document ----

    @Test
    fun documentEmailChecksAndParsing() {
        assertEquals(NativeSourceProblem.RECIPIENTS, nativeDocumentEmailRequest(" , ", "", "original", false).problem)
        assertEquals(NativeSourceProblem.RECIPIENTS,
            nativeDocumentEmailRequest((1..11).joinToString(",") { "p$it@example.com" }, "", "original", false).problem)
        val bad = nativeDocumentEmailRequest("anna@example.com, bob", "", "original", false)
        assertEquals(NativeSourceProblem.ADDRESS, bad.problem)
        assertEquals("bob", bad.detail)
        assertEquals(NativeSourceProblem.MESSAGE_LONG, nativeDocumentEmailRequest("a@example.com", "x".repeat(2001), "original", false).problem)
        assertEquals(NativeSourceProblem.SEARCHABLE, nativeDocumentEmailRequest("a@example.com", "", "searchable", false).problem)
        val body = nativeDocumentEmailRequest("a@example.com, a@example.com", "Hi", "searchable", true).body!!
        assertEquals("searchable", body.getString("attachment"))
        assertEquals("Hi", body.getString("message"))
        val data = NativeDocumentEmail.fromJson(JSONObject().put("configured", true).put("from_email", "ripiano@example.com")
            .put("sends", JSONArray().put(JSONObject().put("id", id).put("recipients", "a@example.com").put("status", "queued")
                .put("detail", "").put("created_at", "2026-12-09T10:00:00+00:00"))))
        assertTrue(data.queued)
        assertFalse(data.copy(sends = data.sends.map { it.copy(status = "sent") }).queued)
        assertEquals("/api/documents/$id/email", nativeDocumentEmailPath(id))
    }

    @Test
    fun tokenForbiddenExplainsSigningInDirectly() {
        val error = NativeApiException("API tokens cannot send documents out of Ripiano", 403)
        assertEquals("direct", nativeAutomationError(error, usingToken = true, fallback = "f", signInDirectly = "direct", forbidden = "x"))
        assertEquals("API tokens cannot send documents out of Ripiano",
            nativeAutomationError(error, usingToken = false, fallback = "f", signInDirectly = "direct", forbidden = "x"))
    }

    // ---- Readable text ----

    @Test
    fun sourceDescriptionsInBothLanguages() {
        val s3 = NativeSource(id = id, name = "Scans", kind = "s3", bucket = "scans", path = "inbox/", includePatterns = "*.pdf",
            processedPath = "done/", retentionDays = 1, pollMinutes = 15)
        assertEquals("scans/inbox/ · including subfolders, names like *.pdf; then moved to done/ and deleted after 1 day. Checked every 15 minutes.",
            text(Locale.ENGLISH).source(s3))
        assertEquals("scans/inbox/ · sottocartelle incluse, nomi come *.pdf; poi spostati in done/ ed eliminati dopo 1 giorno. Controllo ogni 15 minuti.",
            text(Locale.ITALIAN).source(s3))
        val bot = NativeSource(id = id, name = "Bot", kind = "telegram")
        assertEquals("Telegram bot · no chat allowed yet: send /start to the bot · checked every minute.", text(Locale.ENGLISH).source(bot))
        val builtin = NativeSource(id = id, name = "Consume", kind = "folder", builtin = true, after = "delete", recursive = false, pollMinutes = 1)
        assertEquals("Built in: drop files into the mounted consume folder; removed after import. Checked every minute.",
            text(Locale.ENGLISH).source(builtin))
        assertEquals("Google Drive /Scans · this folder only; left in place. Checked every 5 minutes.",
            text(Locale.ENGLISH).source(NativeSource(id = id, name = "D", kind = "gdrive", path = "Scans", recursive = false, after = "keep",
                pollMinutes = 5)))
        assertEquals("Problem: Access denied", text(Locale.ENGLISH).status(s3.copy(status = NativeSourceStatus(lastError = "Access denied"))) { it })
    }

    @Test
    fun agentAndLearningWords() {
        val words = text(Locale.ENGLISH)
        assertEquals("Read OCR text", words.scope("documents:text", emptyMap()))
        assertEquals("New thing", words.scope("documents:new", mapOf("documents:new" to "New thing")))
        assertEquals("Asked for an action Ripiano does not offer (“delete all”)", words.tool("delete_all"))
        val revoked = NativeAgentGrant.fromJson(grant(revoked = "2026-12-02T00:00:00+00:00").put("revoked_reason", "password_changed"))!!
        assertEquals("Revoked because your password changed", words.grantState(revoked) { it.take(10) })
        assertEquals("Active · Expires 2099-01-01", words.grantState(NativeAgentGrant.fromJson(grant())!!) { it.take(10) })
        val kind = NativeLearnedKind(30, true, 0.9, 0.5, 0.97, 15)
        assertEquals("Learned from 30 documents · on documents it had not seen, 90% of its suggestions were right, and it suggested something for 50% of them",
            words.learned("correspondents", kind))
        val model = NativeFilingModel.fromJson(JSONObject().put("auto_min_tested", 20).put("auto_min_precision", 0.95))
        assertEquals("Automatic filing needs 5 more high-confidence test suggestions", words.auto(kind, model))
        assertEquals("Sent to a@example.com", words.emailStatus(NativeEmailSend(id, "a@example.com", "sent", "", "")))
    }
}
