package com.liliumapps.tesselpass.domain

/** Combining entries that are the same account saved more than once (see [SecurityAnalyzer.duplicates]). */
object Duplicates {

    /**
     * [keep] with what it lacks taken from [others], in their order: empty fields, a one-time
     * code, custom fields it has no field of that name for, tags, notes it doesn't already hold,
     * and an icon. Its own values always win; attachments stay with the others.
     */
    fun merge(keep: VaultItem, others: List<VaultItem>): VaultItem = others.fold(keep) { acc, other ->
        val fields = acc.fields.toMutableMap()
        other.fields.forEach { (key, value) -> if (fields[key].isNullOrBlank() && value.isNotBlank()) fields[key] = value }
        val labels = acc.customFields.map { it.label }.toSet()
        val notes = when {
            other.notes.isBlank() || acc.notes.contains(other.notes.trim()) -> acc.notes
            acc.notes.isBlank() -> other.notes
            else -> acc.notes.trimEnd() + "\n\n" + other.notes.trim()
        }
        val takeTotp = !acc.hasTotp && other.hasTotp
        acc.copy(
            fields = fields,
            customFields = acc.customFields + other.customFields.filter { it.label !in labels },
            tags = (acc.tags + other.tags).distinctBy(VaultLimits::tagKey),
            notes = notes,
            favorite = acc.favorite || other.favorite,
            icon = acc.icon ?: other.icon,
            expiresAt = acc.expiresAt ?: other.expiresAt,
            totpSecret = if (takeTotp) other.totpSecret else acc.totpSecret,
            totpDigits = if (takeTotp) other.totpDigits else acc.totpDigits,
            totpPeriod = if (takeTotp) other.totpPeriod else acc.totpPeriod,
            totpAlgorithm = if (takeTotp) other.totpAlgorithm else acc.totpAlgorithm,
            totpSteam = if (takeTotp) other.totpSteam else acc.totpSteam,
        )
    }
}
