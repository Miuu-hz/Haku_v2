package com.bbpillow.haku

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.widget.Toast

// No SEND_SMS / READ_CONTACTS: the user finishes the send in their own app, and the picker grants one-off read of the picked row.

/** SMS or RCS (Google Messages upgrades to RCS itself): opens the composer with the draft, the user presses send. */
internal fun launchSmsOrRcs(context: Context, phone: String, body: String) {
  val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${phone.trim()}")).putExtra("sms_body", body)
  launchOrToast(context, intent, "ไม่พบแอปส่งข้อความ")
}

/** LINE or any other chat: the system share sheet with the draft as text. */
internal fun launchShareText(context: Context, body: String) {
  val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, body)
  launchOrToast(context, Intent.createChooser(send, "ส่งงาน"), "ไม่พบแอปสำหรับแชร์ข้อความ")
}

/** Mail composer with prefilled recipient, subject and body; the user presses send. */
internal fun launchMail(context: Context, to: String, subject: String, body: String) {
  val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
    .putExtra(Intent.EXTRA_EMAIL, arrayOf(to.trim()))
    .putExtra(Intent.EXTRA_SUBJECT, subject)
    .putExtra(Intent.EXTRA_TEXT, body)
  launchOrToast(context, intent, "ไม่พบแอปอีเมล")
}

private fun launchOrToast(context: Context, intent: Intent, failure: String) {
  runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    .onFailure { Toast.makeText(context, failure, Toast.LENGTH_SHORT).show() }
}

internal fun pickContactIntent() = Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)

internal fun pickEmailIntent() = Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Email.CONTENT_URI)

/** Name and number of the contact the picker returned; null when it cannot be read. Never logged. */
internal fun readPickedContact(context: Context, uri: Uri?): Pair<String, String?>? {
  uri ?: return null
  val columns = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER)
  return runCatching {
    context.contentResolver.query(uri, columns, null, null, null)?.use { c ->
      if (c.moveToFirst()) (c.getString(0) ?: "") to c.getString(1) else null
    }
  }.getOrNull()?.takeIf { it.first.isNotBlank() || !it.second.isNullOrBlank() }
}

/** Name and email address of the contact email the picker returned; null when it cannot be read. Never logged. */
internal fun readPickedEmail(context: Context, uri: Uri?): Pair<String, String?>? {
  uri ?: return null
  // Email.DISPLAY_NAME is data4 (the label inside "Name <addr>"), usually empty: read the contact's name instead
  val columns = arrayOf(ContactsContract.Contacts.DISPLAY_NAME, ContactsContract.CommonDataKinds.Email.ADDRESS)
  return runCatching {
    context.contentResolver.query(uri, columns, null, null, null)?.use { c ->
      if (c.moveToFirst()) (c.getString(0) ?: "") to c.getString(1) else null
    }
  }.getOrNull()?.takeIf { it.first.isNotBlank() || !it.second.isNullOrBlank() }
}
