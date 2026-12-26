package Akari.NCM.player

import Akari.NCM.player.data.AppUpdateManager
import Akari.NCM.player.player.AmePlayerEngine
import Akari.NCM.player.data.VideoCacheManager
import Akari.NCM.player.player.AmePlaybackService
import Akari.NCM.player.player.floating.FloatingLyricController
import Akari.NCM.player.player.video.PlayerDynamicBgController
import Akari.NCM.player.ui.screen.MainScreen
import Akari.NCM.player.ui.theme.AmePlayerTheme
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import Akari.NCM.player.core.AppLogger
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var playerEngine: AmePlayerEngine

    @Inject
    lateinit var dynamicBgController: PlayerDynamicBgController

    @Inject
    lateinit var floatingLyricController: FloatingLyricController

    @Inject
    lateinit var videoCacheManager: VideoCacheManager

    private val openPlayerRequests = kotlinx.coroutines.flow.MutableStateFlow(0)
    private val openRecognitionRequests = kotlinx.coroutines.flow.MutableStateFlow(0)
    private var controllerFuture: ListenableFuture<MediaController>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLogger.i("AME_DEBUG", "MainActivity onCreate started")
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = androidx.activity.SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            )
        )
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                        android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    } else {
                        android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
            }
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        
        Akari.NCM.player.data.ThemePrefs.init(this)

        lifecycleScope.launch {
            AppUpdateManager.checkUpdateOnStartup(applicationContext)
        }

        if (intent?.getBooleanExtra("open_player", false) == true) {
            openPlayerRequests.value++
        }
        if (intent?.getBooleanExtra(
                Akari.NCM.player.data.recognition.AudioRecognitionLiveNotificationManager.EXTRA_OPEN_AUDIO_RECOGNITION,
                false
            ) == true
        ) {
            openRecognitionRequests.value++
        }

        // 启动前台播放服务，让 ExoPlayer 与 MediaSession 在后台持续存活
        runCatching {
            startService(Intent(this, AmePlaybackService::class.java))
        }

        setContent {
            AmePlayerTheme {
                MainScreen(
                    playerEngine = playerEngine,
                    openPlayerRequests = openPlayerRequests,
                    openRecognitionRequests = openRecognitionRequests,
                    dynamicBgController = dynamicBgController,
                    floatingLyricController = floatingLyricController,
                    videoCacheManager = videoCacheManager
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        runCatching {
            val sessionToken = SessionToken(this, ComponentName(this, AmePlaybackService::class.java))
            controllerFuture = MediaController.Builder(this, sessionToken).buildAsync()
        }.onFailure { e ->
            AppLogger.w("AME_DEBUG", "Failed to bind MediaController to AmePlaybackService", e)
        }
    }

    override fun onStop() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("open_player", false)) {
            openPlayerRequests.value++
        }
        if (intent.getBooleanExtra(
                Akari.NCM.player.data.recognition.AudioRecognitionLiveNotificationManager.EXTRA_OPEN_AUDIO_RECOGNITION,
                false
            )
        ) {
            openRecognitionRequests.value++
        }
    }

    override fun onDestroy() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        super.onDestroy()
    }
}
