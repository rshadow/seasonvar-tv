package ru.seasonvar.tv.ui.update

import android.content.Context
import ru.seasonvar.core.R
import ru.seasonvar.tv.data.update.ReleaseNotes
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class UpdatePresentation(
    val releaseVersion: String?,
    val releaseStatus: Int?,
    val assetMissing: Boolean,
    val installText: String?,
    val installBusy: Boolean,
    val canInstall: Boolean,
    val notesStatus: Int?,
    val notesChecking: Boolean,
)

fun UpdateUiState.presentation(context: Context): UpdatePresentation {
    val known = checked && !checking
    val installBusy = downloading || installRequested || installing
    return UpdatePresentation(
        releaseVersion = release?.version.takeIf { known },
        releaseStatus = if (known && failure == null) when {
            available -> R.string.update_available
            release == null -> R.string.update_none
            else -> R.string.update_current
        } else null,
        assetMissing = known && available && release?.asset == null,
        installText = if (available && release?.asset != null) when {
            downloading -> context.getString(R.string.update_downloading, percent)
            ready != null -> context.getString(R.string.update_install)
            else -> context.getString(R.string.update_download)
        } else null,
        installBusy = installBusy,
        canInstall = !checking && !installBusy && available && release?.asset != null,
        notesStatus = when {
            notesFailed && notes.isEmpty() -> R.string.release_notes_error
            notesFailed -> R.string.release_notes_cached
            !notesLoading && notes.isEmpty() -> R.string.release_notes_empty
            else -> null
        },
        notesChecking = notesLoading && notes.isEmpty(),
    )
}

data class ReleaseNotesPresentation(val version: String, val installed: Boolean, val date: String, val body: String)

private val releaseDateFormat = DateTimeFormatter.ofPattern("dd.MM.uuuu", Locale.ROOT)
private val markdownBullet = Regex("(?m)^([ \t]*)[-*+] +")

fun ReleaseNotes.presentation(installedVersion: String, zone: ZoneId = ZoneId.systemDefault()): ReleaseNotesPresentation =
    ReleaseNotesPresentation(version, isInstalled(installedVersion),
        Instant.parse(publishedAt).atZone(zone).toLocalDate().format(releaseDateFormat),
        body.trim().replace(markdownBullet, "$1• "))
