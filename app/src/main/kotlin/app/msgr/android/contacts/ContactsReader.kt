package app.msgr.android.contacts

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import java.util.Locale

/**
 * The address book's phone numbers and the names of the contacts they belong to (MSGR-2.8-ANDROID; names added by
 * MSGR-2.11-ANDROID), and nothing else: the query projects NUMBER, NORMALIZED_NUMBER and DISPLAY_NAME only — never a
 * photo, email or any other column — and runs only while READ_CONTACTS is held (checked right here, so a revoked
 * permission reads as an empty book rather than a crash). The numbers go into :core's ContactDiscovery, which hashes
 * them; none is logged or uploaded as-is. The names never enter discovery: they are used only to title a match that
 * has no profile name or username, stored only in SQLCipher's contacts.contact_name, never logged and never uploaded.
 *
 * Blocking content-provider I/O: call it off the main thread.
 */
object ContactsReader {
    private const val NUMBER = 0
    private const val NORMALIZED = 1
    private const val NAME = 2

    /** True while the user has granted READ_CONTACTS. */
    fun granted(context: Context): Boolean {
        val state = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS)
        return state == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Every phone row in the address book — its number (the provider's E.164 form when it has one) and its contact's
     * display name — in provider order; empty without permission.
     */
    // detekt ReturnCount: two guard clauses (no permission, no provider), then the read.
    @Suppress("ReturnCount")
    fun entries(context: Context): List<PhoneEntry> {
        if (!granted(context)) return emptyList()
        val phone = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val projection =
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            )
        val cursor = context.contentResolver.query(phone, projection, null, null, null) ?: return emptyList()
        return cursor.use {
            buildList {
                while (it.moveToNext()) {
                    val normalized = if (it.isNull(NORMALIZED)) null else it.getString(NORMALIZED)
                    val raw = if (it.isNull(NUMBER)) null else it.getString(NUMBER)
                    val name = if (it.isNull(NAME)) null else it.getString(NAME)
                    (normalized ?: raw)?.let { number -> add(PhoneEntry(number, name)) }
                }
            }
        }
    }

    /**
     * The national-number normalizer :core's PhoneNumbers takes: PhoneNumberUtils.formatNumberToE164 in the device's
     * region — the SIM's country, else the network's, else the locale's (no READ_PHONE_STATE needed for either).
     */
    fun nationalNormalizer(context: Context): (String) -> String? {
        val telephony = context.getSystemService(TelephonyManager::class.java)
        val region =
            listOfNotNull(telephony?.simCountryIso, telephony?.networkCountryIso, Locale.getDefault().country)
                .firstOrNull { it.isNotBlank() }
                ?.uppercase(Locale.ROOT)
        return { number -> region?.let { PhoneNumberUtils.formatNumberToE164(number, it) } }
    }
}
