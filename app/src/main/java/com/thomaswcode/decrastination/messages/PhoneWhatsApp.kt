package com.thomaswcode.decrastination.messages

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import android.os.Environment
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.Settings
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.thomaswcode.decrastination.data.Secret
import com.thomaswcode.decrastination.data.SecretStore
import java.io.File

/**
 * What this phone has of WhatsApp for [Messages]: its backup folder, which takes access to all files to look in; the backup's key, from
 * the encrypted secrets; Android's SQLite to read it with; and your contacts, to name its chats by.
 */
class PhoneWhatsApp(private val app: Context, private val secrets: SecretStore) : Messages.Ports {
    @Suppress("DEPRECATION") // WhatsApp's own folder: no app-specific directory or picker reaches it.
    private val folder = File(Environment.getExternalStorageDirectory(), "Android/media/$WHATSAPP/WhatsApp/Databases")

    override fun files(): List<BackupFile>? {
        if (!filesAllowed()) return null
        return folder.listFiles().orEmpty().filter { it.isFile }.map { BackupFile(it.name, it.length(), it.lastModified()) }
    }

    override fun read(file: BackupFile): ByteArray = File(folder, file.name).readBytes()

    override fun key(): String? = secrets[Secret.WhatsAppKey]?.let(Crypt15::key)

    override val reader = BackupReader(AndroidSql, File(app.cacheDir, "whatsapp"), ::names)

    override fun sendSoon() = MessagesWorker.soon(app)

    /** Your contacts' names by their numbers, as WhatsApp writes one: the country's code and the rest, digits alone. */
    private fun names(numbers: Set<String>): Map<String, String> {
        if (numbers.isEmpty() || !contactsAllowed(app)) return emptyMap()
        val country = app.getSystemService(TelephonyManager::class.java)?.let { it.simCountryIso.ifEmpty { it.networkCountryIso } }?.uppercase()?.ifEmpty { null } ?: "GB"
        val found = HashMap<String, String>()
        app.contentResolver.query(Phone.CONTENT_URI, arrayOf(Phone.NUMBER, Phone.NORMALIZED_NUMBER, Phone.DISPLAY_NAME), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(2)?.takeIf { it.isNotBlank() } ?: continue
                val number = c.getString(1) ?: c.getString(0)?.let { PhoneNumberUtils.formatNumberToE164(it, country) } ?: continue
                val digits = number.filter(Char::isDigit)
                if (digits in numbers) found.putIfAbsent(digits, name)
            }
        }
        return found
    }

    /** Whether the app may look in WhatsApp's folder: access to all files, Android 11's and later. */
    fun filesAllowed(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()

    private object AndroidSql : SqlFile {
        override fun open(file: File, use: (query: (String, (SqlRow) -> Unit) -> Unit) -> Unit) {
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                use { sql, row ->
                    db.rawQuery(sql, null).use { c ->
                        val at = object : SqlRow {
                            override fun text(column: Int): String? = c.getString(column)

                            override fun number(column: Int): Long = c.getLong(column)
                        }
                        while (c.moveToNext()) row(at)
                    }
                }
            }
        }
    }

    companion object {
        const val WHATSAPP = "com.whatsapp"
        const val CONTACTS = Manifest.permission.READ_CONTACTS

        fun contactsAllowed(context: Context): Boolean = ContextCompat.checkSelfPermission(context, CONTACTS) == PackageManager.PERMISSION_GRANTED

        /** Whether Android has given [WhatsAppListener] the phone's notifications, which it says as a list of components. */
        fun notificationsAllowed(context: Context): Boolean =
            Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty().split(':')
                .mapNotNull(ComponentName::unflattenFromString).any { it == ComponentName(context, WhatsAppListener::class.java) }

        /** Android's page where access to all files is given. */
        fun filesPage(context: Context): Intent? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, "package:${context.packageName}".toUri()) else null

        /** Android's page where access to notifications is given. */
        fun notificationsPage(context: Context): Intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(context, WhatsAppListener::class.java).flattenToString())
        } else {
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        }
    }
}
