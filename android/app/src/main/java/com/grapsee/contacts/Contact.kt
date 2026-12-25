package com.grapsee.contacts

import java.text.Normalizer
import java.util.Locale
import java.util.UUID

data class Contact(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val organization: String = "",
    val phone: String = "",
    val email: String = "",
    val note: String = "",
    val favorite: Boolean = false,
    val title: String = "",
    val department: String = "",
    val birthday: String = "",
    val website: String = "",
    val address: String = "",
    val secondaryPhone: String = "",
    val secondaryEmail: String = "",
) {
    // The display name is trimmed for the existing editor convention. Keep
    // authored fields, including alternate numbers, notes and spacing, intact.
    fun clean() = copy(name = name.trim())

    fun problem(): String? =
        when {
            name.trim().isEmpty() -> "Add a name to save this contact."
            name.length > 120 ||
                organization.length > 160 ||
                phone.length > 80 ||
                email.length > 254 ||
                note.length > 2000 || title.length > 160 || department.length > 160 || birthday.length > 80 ||
                website.length > 500 || address.length > 500 || secondaryPhone.length > 80 || secondaryEmail.length > 254 -> "One field is too long. Shorten it and try again."
            else -> null
        }

    fun dialDigits(): String? {
        val raw = phone.trim()
        // One optional balanced prefix group; no extensions, service codes,
        // embedded plus, trailing parentheses, controls or non-decimal numerals.
        val syntax = Regex("""\+?(?:(?:\p{Nd}{1,3}[\p{Zs}-]*)?\(\p{Nd}{1,5}\)[\p{Zs}-]*)?\p{Nd}+(?:[\p{Zs}-]+\p{Nd}+)*""")
        if (!syntax.matches(raw)) return null
        val digits = buildString {
            raw.codePoints().forEach { cp ->
                if (Character.getType(cp)==Character.DECIMAL_DIGIT_NUMBER.toInt()) {
                    val digit=Character.digit(cp,10)
                    if(digit in 0..9) append('0'+digit)
                }
            }
        }
        return if (digits.length in 3..15 && (!raw.startsWith("+") || digits.first()!='0'))
            (if(raw.startsWith("+"))"+" else "")+digits else null
    }

    fun mailAddress(): String? {
        val raw=email.trim()
        if(raw.length>254||raw.count{it=='@'}!=1)return null
        val local=raw.substringBefore('@');val domain=raw.substringAfter('@')
        if(local.length !in 1..64||!Regex("[A-Za-z0-9._+%-]+").matches(local)||
            local.startsWith(".")||local.endsWith(".")||".." in local)return null
        val parts=domain.split('.')
        if(parts.size<2||!Regex("[A-Za-z]{2,63}").matches(parts.last())||
            parts.any{!Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?").matches(it)})return null
        return raw
    }

}

object Directory {
    private fun folded(s: String): String {
        var latin = false
        val out = StringBuilder()
        Normalizer.normalize(s, Normalizer.Form.NFD).codePoints().forEach { cp ->
            val mark =
                Character.getType(cp) in
                    setOf(
                        Character.NON_SPACING_MARK.toInt(),
                        Character.COMBINING_SPACING_MARK.toInt(),
                        Character.ENCLOSING_MARK.toInt(),
                    )
            if (!mark) latin = Character.UnicodeScript.of(cp) == Character.UnicodeScript.LATIN
            if (!mark || !latin) out.appendCodePoint(cp)
        }
        return Normalizer.normalize(out.toString(), Normalizer.Form.NFC).lowercase(Locale.ROOT)
    }

    // Search only: decimal digits from any script share a comparison key.
    // Stored numbers and dial handoff validation still use the original text.
    private fun phoneDigits(text: String): String =
        buildString {
            text.codePoints().forEach { cp ->
                val digit = Character.digit(cp, 10)
                if (digit >= 0) append('0' + digit)
            }
        }

    private fun phoneQueryDigits(query: String): String? =
        query.takeIf { text ->
                text.codePoints().allMatch { cp ->
                    Character.digit(cp, 10) >= 0 ||
                        Character.getType(cp) == Character.SPACE_SEPARATOR.toInt() ||
                        cp == '+'.code || cp == '('.code || cp == ')'.code || cp == '-'.code
                }
            }
            ?.let(::phoneDigits)
            ?.takeIf { it.length >= 3 }

    fun listCaption(contact: Contact): String =
        contact.organization.ifBlank {
            contact.email.ifBlank { contact.phone.ifBlank { contact.secondaryEmail.ifBlank { contact.secondaryPhone.ifBlank { "Contact" } } } }
        }

    // Compare the labels that are present in the list, not every field in the address book.
    // A group gets hints only if the visible set can be disambiguated without exposing a full number.
    fun listPhoneSuffixes(visible: List<Contact>): Map<String, String> =
        buildMap {
            val groups =
                visible.groupBy {
                    Triple(
                        Normalizer.normalize(it.name, Normalizer.Form.NFC),
                        Normalizer.normalize(listCaption(it), Normalizer.Form.NFC),
                        it.favorite,
                    )
                }
            for (group in groups.values) {
                if (group.size < 2) continue
                val suffixes = group.mapNotNull { contact ->
                    listPhoneSuffix(contact.phone)?.let { contact.id to it }
                }
                if (suffixes.size != group.size || suffixes.map { it.second }.toSet().size != group.size) {
                    continue
                }
                putAll(suffixes)
            }
        }

    // Require balanced prefix grouping and a continuous last four. A numeric
    // annotation such as "(77)" must not be mistaken for the phone ending.
    private val listNumberPattern =
        Regex("""\+?(?:(?:\p{Nd}{1,3}[\p{Zs}-]+)?\(\p{Nd}{1,5}\)[\p{Zs}-]*)?(?:\p{Nd}{1,5}[\p{Zs}-]+)*\p{Nd}{4,15}""")

    private fun listPhoneSuffix(phone: String): String? {
        val number = phone.trim()
        if (!listNumberPattern.matches(number)) return null
        val digits = phoneDigits(number)
        return digits.takeIf { it.length in 7..15 }?.takeLast(4)
    }

    fun visible(all: List<Contact>, query: String, stars: Boolean = false): List<Contact> {
        val q = folded(query.trim())
        val digits = phoneQueryDigits(q)
        return all.filter { c ->
                (!stars || c.favorite) &&
                    (q.isEmpty() ||
                        listOf(c.name, c.organization, c.email, c.phone, c.secondaryEmail, c.secondaryPhone, c.title, c.department, c.birthday, c.website, c.address).any {
                            folded(it).contains(q)
                        } ||
                        (digits != null && listOf(c.phone,c.secondaryPhone).any { phoneDigits(it).contains(digits) }))
            }
            .sortedWith(compareBy<Contact> { folded(it.name) }.thenBy { it.id })
    }

    fun put(all: List<Contact>, draft: Contact): List<Contact> {
        val saved = draft.clean()
        require(saved.problem() == null)
        return all.filterNot { it.id == saved.id } + saved
    }

    fun remove(all: List<Contact>, id: String) = all.filterNot { it.id == id }
}
