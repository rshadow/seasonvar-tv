package ru.seasonvar.tv.ui.update

import android.content.ActivityNotFoundException
import android.content.Intent
import ru.seasonvar.core.R
import ru.seasonvar.tv.data.update.UpdateInstaller
import ru.seasonvar.tv.data.update.UpdatePackageException

fun UpdateViewModel.openInstallation(
    installer: UpdateInstaller,
    launchPermission: (Intent) -> Unit,
    launchInstaller: (Intent) -> Unit,
) {
    if (!state.value.installRequested) return
    installRequestHandled()
    try {
        if (installer.permissionGranted()) forwardToInstaller(installer, launchInstaller)
        else launchPermission(installer.permissionIntent())
    } catch (_: ActivityNotFoundException) { installationFailed(UpdateFailure.INSTALLER) }
    catch (_: SecurityException) { installationFailed(UpdateFailure.INSTALLER) }
}

fun UpdateViewModel.installationPermissionReturned(installer: UpdateInstaller, launch: (Intent) -> Unit) {
    if (installer.permissionGranted()) forwardToInstaller(installer, launch)
    else installationFailed(UpdateFailure.PERMISSION)
}

private fun UpdateViewModel.forwardToInstaller(installer: UpdateInstaller, launch: (Intent) -> Unit) {
    try {
        val file = state.value.ready ?: throw UpdatePackageException()
        launch(installer.installIntent(file))
    } catch (_: ActivityNotFoundException) { installationFailed(UpdateFailure.INSTALLER) }
    catch (_: SecurityException) { installationFailed(UpdateFailure.INSTALLER) }
    catch (_: UpdatePackageException) { installationFailed(UpdateFailure.PACKAGE) }
}

fun updateFailureText(failure: UpdateFailure) = when (failure) {
    UpdateFailure.NETWORK -> R.string.update_network_error
    UpdateFailure.HTTP -> R.string.update_http_error
    UpdateFailure.FORMAT -> R.string.update_format_error
    UpdateFailure.INTEGRITY -> R.string.update_integrity_error
    UpdateFailure.SIGNATURE -> R.string.update_signature_error
    UpdateFailure.PACKAGE -> R.string.update_package_error
    UpdateFailure.PERMISSION -> R.string.update_permission_error
    UpdateFailure.INSTALLER -> R.string.update_installer_error
}
