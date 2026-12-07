package com.bbpillow.haku.security.backup

open class BackupException(message: String, cause: Throwable? = null) : Exception(message, cause)

class BackupAuthException(cause: Throwable? = null) : BackupException(BackupErrorMessages.AUTH_ERROR_THAI, cause)

class BackupFormatException(message: String, cause: Throwable? = null) : BackupException(message, cause)

class BackupIoException(message: String, cause: Throwable? = null) : BackupException(message, cause)

object BackupErrorMessages {
  const val AUTH_ERROR_THAI = "รหัสไม่ถูก หรือไฟล์เสีย"
}
