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
 * The address book's phone numbers (MSGR-2.8-ANDROID), and nothing else: the query projects NUMBER and
 * NORMALIZED_NUMBER only — never a display name, photo or any other column — and runs only while READ_CONTACTS is
 * held (checked right here, so a revoked permission reads as an empty book rather than a crash). The numbers go
 * straight into :core's ContactDiscovery, which hashes them; none is stored, logged or uploaded as-is.
 *
 * Blocking content-provider I/O: call it off the main thread.
 */
object ContactsReader {
    /** True while the user has granted READ_CONTACTS. */
    fun granted(context: Context): Boolean {
        val state = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS)
        return state == PackageManager.PERMISSION_GRANTED
    }

    /** Every phone number in the address book (the provider's E.164 form when it has one); empty without permission. */
    // detekt ReturnCount: two guard clauses (no permission, no provider), then the read.
    @Suppress("ReturnCount")
    fun numbers(context: Context): List<String> {
        if (!granted(context)) return emptyList()
        val phone = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val projection =
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER,
            )
        val cursor = context.contentResolver.query(phone, projection, null, null, null) ?: return emptyList()
        return cursor.use {
            buildList {
                while (it.moveToNext()) {
                    val normalized = if (it.isNull(1)) null else it.getString(1)
                    val raw = if (it.isNull(0)) null else it.getString(0)
                    (normalized ?: raw)?.let(::add)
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
