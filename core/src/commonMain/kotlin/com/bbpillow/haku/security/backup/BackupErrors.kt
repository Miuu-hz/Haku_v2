package com.bbpillow.haku.security.backup

open class BackupException(message: String, cause: Throwable? = null) : Exception(message, cause)

class BackupAuthException(cause: Throwable? = null) : BackupException(BackupErrorMessages.AUTH_ERROR_THAI, cause)

class BackupFormatException(message: String, cause: Throwable? = null) : BackupException(message, cause)

class BackupIoException(message: String, cause: Throwable? = null) : BackupException(message, cause)

object BackupErrorMessages {
  const val AUTH_ERROR_THAI = "รหัสไม่ถูก หรือไฟล์เสีย"
}

object BackupNoticeText {
  fun thaiBackupResult(fileCount: Int, attachmentFileCount: Int, unreadableCount: Int): String =
    if (unreadableCount > 0) {
      "สำรองข้อมูลแล้ว แต่มี $unreadableCount ไฟล์ที่อ่านไม่ได้และไม่อยู่ในไฟล์สำรอง ($fileCount ไฟล์ · ไฟล์แนบ $attachmentFileCount ไฟล์)"
    } else {
      "สำรองข้อมูลแล้ว ($fileCount ไฟล์ · ไฟล์แนบ $attachmentFileCount ไฟล์)"
    }
}
