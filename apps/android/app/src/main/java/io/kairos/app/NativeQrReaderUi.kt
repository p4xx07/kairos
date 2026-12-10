package io.ripiano.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** "Read QR" in the Library's intake row: a QR icon with a short label, described in full for screen readers. */
@Composable
internal fun ReadQrButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val description = stringResource(R.string.qr_read)
    OutlinedButton(onClick, modifier.heightIn(min = 48.dp).semantics { contentDescription = description },
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
        Icon(painterResource(R.drawable.qr_code), contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(4.dp))
        Text(stringResource(R.string.qr_read_short))
    }
}

/** What a scanned code turned out to be: a pagoPA notice to add, a label being looked up, or plain text. */
@Composable
internal fun QrResultDialog(qr: NativeQrState, reader: NativeQrReader) {
    when (val code = qr.code) {
        is NativeScannedCode.PagoPa -> PagoPaSheet(qr, code.notice, reader)
        is NativeScannedCode.Sticker -> LabelDialog(qr, code.code, reader)
        is NativeScannedCode.Location -> LabelDialog(qr, code.code, reader)
        is NativeScannedCode.Other -> AlertDialog(onDismissRequest = reader::dismiss,
            title = { Text(stringResource(R.string.qr_other_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.qr_other_help))
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Tone.card)) {
                        Text(code.text.take(2000), Modifier.padding(12.dp))
                    }
                }
            },
            confirmButton = {
                val label = stringResource(R.string.qr_text_label)
                TextButton({ reader.copy(code.text, label) }) { Text(stringResource(R.string.qr_copy)) }
            },
            dismissButton = { TextButton(reader::dismiss) { Text(stringResource(R.string.close)) } })
    }
}

@Composable
private fun PagoPaSheet(qr: NativeQrState, notice: NativePagoPaNotice, reader: NativeQrReader) {
    val titleTooLong = qr.title.trim().length > 300
    AlertDialog(onDismissRequest = { if (!qr.busy) reader.dismiss() },
        title = { Text(stringResource(R.string.qr_pagopa_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.qr_pagopa_help))
                NoticeField(stringResource(R.string.qr_amount), reader.amountText(notice.amountCents))
                NoticeField(stringResource(R.string.qr_notice_code), NativePagoPa.groupNoticeCode(notice.noticeCode))
                NoticeField(stringResource(R.string.qr_creditor), notice.creditorFiscalCode)
                OutlinedTextField(qr.title, { if (it.length <= 400) qr.title = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.title)) }, singleLine = true, enabled = !qr.busy,
                    isError = titleTooLong,
                    supportingText = if (titleTooLong) { { Text(stringResource(R.string.qr_title_too_long)) } } else null)
                if (qr.busy) CircularProgressIndicator()
                if (qr.error.isNotBlank()) Text(qr.error, color = Tone.danger)
            }
        },
        confirmButton = {
            Button(reader::create, enabled = !qr.busy && !titleTooLong) { Text(stringResource(R.string.qr_create)) }
        },
        dismissButton = { TextButton(reader::dismiss, enabled = !qr.busy) { Text(stringResource(R.string.cancel)) } })
}

@Composable
private fun NoticeField(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Tone.muted)
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun LabelDialog(qr: NativeQrState, code: String, reader: NativeQrReader) {
    val location = qr.location
    AlertDialog(onDismissRequest = reader::dismiss,
        title = { Text(location?.name?.ifBlank { code } ?: stringResource(R.string.qr_label_title, code)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (qr.busy) {
                    Text(stringResource(R.string.qr_looking_up, code))
                    CircularProgressIndicator()
                }
                if (qr.error.isNotBlank()) Text(qr.error, color = Tone.danger)
                if (location != null) {
                    Text(pluralStringResource(R.plurals.qr_location_documents, location.total, location.total))
                    location.documents.forEach { document ->
                        TextButton({ reader.openLabelDocument(document) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(document.title.ifBlank { document.stickerCode }, fontWeight = FontWeight.SemiBold)
                                if (document.stickerCode.isNotBlank()) Text(document.stickerCode,
                                    style = MaterialTheme.typography.bodySmall, color = Tone.muted)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(reader::dismiss) { Text(stringResource(R.string.close)) } })
}

/** pagoPA notices recorded on a document, with copy buttons and Mark paid / Undo (hidden on view-only shares). */
@Composable
internal fun PaymentNoticesSection(document: NativeDocument, extras: NativeExtrasState, reader: NativeQrReader) {
    val canEdit = document.access != "view"
    document.paymentNotices.forEach { notice ->
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Tone.card)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.qr_document_notice), style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold)
                val amountLabel = stringResource(R.string.qr_amount)
                CopyRow(amountLabel, reader.amountText(notice.amountCents),
                    notice.amountCents?.let { reader.plainAmount(it) }, reader)
                CopyRow(stringResource(R.string.qr_notice_code), NativePagoPa.groupNoticeCode(notice.noticeCode),
                    notice.noticeCode, reader)
                CopyRow(stringResource(R.string.qr_creditor), notice.creditorFiscalCode,
                    notice.creditorFiscalCode.ifBlank { null }, reader)
                if (notice.paid) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.qr_paid_on, reader.paidDate(notice)), Modifier.weight(1f), color = Tone.accent)
                    if (canEdit) TextButton({ reader.markPaid(notice, false) }, enabled = !extras.paymentBusy) {
                        Text(stringResource(R.string.qr_undo))
                    }
                } else if (canEdit) Button({ reader.markPaid(notice, true) }, enabled = !extras.paymentBusy) {
                    Text(stringResource(R.string.qr_mark_paid))
                } else Text(stringResource(R.string.qr_not_paid), color = Tone.muted)
            }
        }
    }
    if (extras.paymentError.isNotBlank()) Text(extras.paymentError, color = Tone.danger)
}

@Composable
private fun CopyRow(label: String, shown: String, copied: String?, reader: NativeQrReader) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = Tone.muted)
            Text(shown, fontWeight = FontWeight.SemiBold)
        }
        if (copied != null) {
            val description = stringResource(R.string.qr_copy_value, label)
            TextButton({ reader.copy(copied, label) }, Modifier.heightIn(min = 48.dp).semantics { contentDescription = description }) {
                Text(stringResource(R.string.qr_copy))
            }
        }
    }
}
