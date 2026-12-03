package ru.seasonvar.tv.data.playback

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.widget.ProgressBar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import ru.seasonvar.core.R
import ru.seasonvar.tv.app.SeasonvarServices
import ru.seasonvar.tv.data.ResumePoint

data class PlayerOption(val component: String?, val label: String)

private fun videoIntent(uri: Uri) = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/*")

fun playerOptions(context: Context, selected: String?): List<PlayerOption> {
    val manager = context.packageManager
    val options = manager.queryIntentActivities(videoIntent(Uri.parse("https://example.invalid/video.mp4")),
        PackageManager.MATCH_DEFAULT_ONLY).filter { it.activityInfo.exported && it.activityInfo.packageName != context.packageName }
        .map { PlayerOption(ComponentName(it.activityInfo.packageName, it.activityInfo.name).flattenToString(), it.loadLabel(manager).toString()) }
        .distinctBy { it.component }.sortedBy { it.label }
    return buildList {
        add(PlayerOption(null, context.getString(R.string.builtin_player)))
        addAll(options)
        if (selected != null && options.none { it.component == selected })
            add(PlayerOption(selected, context.getString(R.string.player_uninstalled)))
    }
}

fun playbackIntent(context: Context, request: PlaybackRequest, builtin: Class<out Activity>): Intent {
    val selection = (context.applicationContext as SeasonvarServices).appSettings.externalPlayer.value
    if (selection == null) return Intent(context, builtin).putExtras(request.toBundle())
    return Intent(context, ExternalPlaybackActivity::class.java).putExtras(request.toBundle())
        .putExtra("target", selection).putExtra("builtin", builtin.name)
}

class ExternalPlaybackActivity : Activity() {
    private val scope = MainScope()
    private val services get() = application as SeasonvarServices
    private lateinit var request: PlaybackRequest
    private var launched = false
    private var failure = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        request = playbackRequestFrom(intent.extras) ?: run { finish(); return }
        setContentView(ProgressBar(this))
        launched = savedInstanceState?.getBoolean("launched") == true
        failure = savedInstanceState?.getInt("failure") ?: 0
        if (failure != 0) showFailure(failure) else if (!launched) open()
    }

    private fun open() = scope.launch {
        try {
            val component = ComponentName.unflattenFromString(intent.getStringExtra("target").orEmpty())
                ?: throw android.content.ActivityNotFoundException()
            val info = try {
                packageManager.getActivityInfo(component, 0)
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
            if (info == null || !info.exported || !info.enabled || !info.applicationInfo.enabled)
                throw android.content.ActivityNotFoundException()
            services.prepareNetwork(services.networkSettings.configuration.value)
            val source = services.videos.resolve(request)
            val target = videoIntent(Uri.parse(source.url)).setComponent(component)
                .putExtra("title", request.title + " · " + request.episodeLabel)
            if (component.packageName in mxPackages) {
                val position = services.playbackProgress.startPosition(request)
                target.putExtra("headers", arrayOf("Referer", request.pageUrl, "User-Agent", playbackUserAgent))
                target.putExtra("return_result", true)
                position?.let { target.putExtra("position", it.coerceIn(0, Int.MAX_VALUE.toLong()).toInt()) }
            }
            if (component.packageName in mxPackages) {
                startActivityForResult(target, 1)
                launched = true
            } else {
                startActivity(target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                setResult(RESULT_OK, request.navigationResult().toIntent())
                finish()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            showFailure(if (error is android.content.ActivityNotFoundException || error is SecurityException)
                R.string.player_uninstalled else playbackFailure(error))
        }
    }

    private fun showFailure(message: Int) {
        failure = message
        AlertDialog.Builder(this).setMessage(message)
            .setPositiveButton(R.string.builtin_player) { _, _ ->
                startActivity(Intent().setClassName(this, intent.getStringExtra("builtin")!!)
                    .putExtras(request.toBundle()).addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT))
                finish()
            }.setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
            .setOnCancelListener { finish() }.show()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 1 || !launched) return
        if (resultCode == RESULT_OK && data?.action == "com.mxtech.intent.result.VIEW") {
            val position = data.getIntExtra("position", -1)
            val completed = data.getStringExtra("end_by") == "playback_completion"
            if (position > 0 || completed) services.playbackProgress.save(
                ResumePoint(request.seasonId, request.translationId, request.episodeId, if (completed) 0L else position.toLong()), completed)
        }
        setResult(RESULT_OK, request.navigationResult().toIntent())
        finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("launched", launched)
        outState.putInt("failure", failure)
        super.onSaveInstanceState(outState)
    }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private companion object {
        val mxPackages = setOf("com.mxtech.videoplayer.ad", "com.mxtech.videoplayer.pro")
    }
}
