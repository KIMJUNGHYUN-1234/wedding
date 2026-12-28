package com.junghyun.koreatvplayer

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.Locale

/**
 * 한국TV 플레이어 메인 화면.
 *
 * 리모컨 조작
 * - OK / Enter / ◀ (드로어 닫힘): 채널 드로어 열기·닫기
 * - ▲ / ▼ 또는 채널 업·다운: 이전·다음 채널 즉시 변경 + 하단 OSD
 * - 메뉴 버튼 / OK 길게 누르기 / 드로어의 "설정": 재생목록 URL 설정 대화상자
 * - 뒤로 가기: 드로어가 열려 있으면 닫고, 아니면 앱 종료
 */
@OptIn(UnstableApi::class)
class MainActivity : Activity() {

    private lateinit var prefs: Prefs

    private lateinit var root: View
    private lateinit var playerView: PlayerView
    private lateinit var bufferingBox: View
    private lateinit var bufferingText: TextView
    private lateinit var errorOverlay: View
    private lateinit var errorTitle: TextView
    private lateinit var errorDetail: TextView
    private lateinit var retryButton: Button
    private lateinit var osdBox: View
    private lateinit var osdNumber: TextView
    private lateinit var osdName: TextView
    private lateinit var osdGroup: TextView
    private lateinit var drawerPanel: View
    private lateinit var drawerCount: TextView
    private lateinit var settingsButton: Button
    private lateinit var categoryList: RecyclerView
    private lateinit var channelList: RecyclerView

    private lateinit var player: ExoPlayer
    private lateinit var channelAdapter: ChannelAdapter
    private lateinit var categoryAdapter: CategoryAdapter

    private val channels = ArrayList<Channel>()
    private val categories = ArrayList<String>()
    private var currentCategory: String = CATEGORY_ALL

    private var currentIndex = -1
    private var drawerOpen = false
    private var errorVisible = false
    private var okDown = false
    private var okLongPressed = false
    private var autoRetries = 0
    private var wasPlayingOnStop = false
    private var settingsDialog: Dialog? = null

    private val handler = Handler(Looper.getMainLooper())

    private val hideOsdRunnable = Runnable { osdBox.visibility = View.GONE }

    private val retryRunnable = Runnable {
        val idx = currentIndex
        if (!isFinishing && !isDestroyed && idx in channels.indices) {
            playChannel(idx, showOsd = false, resetRetries = false)
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_BUFFERING -> showBuffering(true, null)
                Player.STATE_READY -> {
                    showBuffering(false, null)
                    autoRetries = 0
                }
                Player.STATE_ENDED -> {
                    // 라이브 스트림이 끝나면 자동으로 다시 연결한다
                    showBuffering(false, null)
                    scheduleAutoRetry()
                }
                Player.STATE_IDLE -> showBuffering(false, null)
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            showBuffering(false, null)
            if (autoRetries < MAX_AUTO_RETRIES && currentIndex in channels.indices) {
                scheduleAutoRetry()
            } else {
                showStreamError(error)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)

        prefs = Prefs(this)
        bindViews()
        setupPlayer()
        setupDrawer()

        startup()
    }

    /** 휴대폰·태블릿에서 화면을 탭하면 채널 드로어를 연다 (TV 리모컨은 OK / ◀). */
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP && !drawerOpen) {
            openDrawer()
            return true
        }
        return super.onTouchEvent(event)
    }

    private fun bindViews() {
        root = findViewById(R.id.root)
        playerView = findViewById(R.id.playerView)
        bufferingBox = findViewById(R.id.bufferingBox)
        bufferingText = findViewById(R.id.bufferingText)
        errorOverlay = findViewById(R.id.errorOverlay)
        errorTitle = findViewById(R.id.errorTitle)
        errorDetail = findViewById(R.id.errorDetail)
        retryButton = findViewById(R.id.retryButton)
        osdBox = findViewById(R.id.osdBox)
        osdNumber = findViewById(R.id.osdNumber)
        osdName = findViewById(R.id.osdName)
        osdGroup = findViewById(R.id.osdGroup)
        drawerPanel = findViewById(R.id.drawerPanel)
        drawerCount = findViewById(R.id.drawerCount)
        settingsButton = findViewById(R.id.settingsButton)
        categoryList = findViewById(R.id.categoryList)
        channelList = findViewById(R.id.channelList)
    }

    private fun setupPlayer() {
        player = ExoPlayer.Builder(this).build()
        player.addListener(playerListener)
        playerView.useController = false
        playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        playerView.setShutterBackgroundColor(Color.BLACK)
        playerView.player = player
    }

    private fun setupDrawer() {
        channelAdapter = ChannelAdapter { index -> onChannelSelected(index) }
        categoryAdapter = CategoryAdapter { category -> onCategorySelected(category) }

        channelList.layoutManager = LinearLayoutManager(this)
        channelList.adapter = channelAdapter
        channelList.itemAnimator = null

        categoryList.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        categoryList.adapter = categoryAdapter
        categoryList.itemAnimator = null

        settingsButton.setOnClickListener { showSettings() }
        retryButton.setOnClickListener { onRetryClicked() }
    }

    // ------------------------------------------------------------------
    // 재생목록 로딩
    // ------------------------------------------------------------------

    private fun startup() {
        val cached = PlaylistStore.readCache(this)
        if (cached.isNotEmpty()) {
            // 캐시로 즉시 시작하고, 네트워크 갱신은 백그라운드에서 조용히 진행
            applyChannelList(cached)
            val start = pickStartIndex()
            if (start >= 0) playChannel(start, showOsd = false)
            refreshInBackground()
        } else {
            loadFromNetworkFirst()
        }
    }

    private fun loadFromNetworkFirst() {
        showBuffering(true, getString(R.string.loading_playlist))
        PlaylistStore.load(this, prefs.playlistUrl) { result ->
            if (isFinishing || isDestroyed) return@load
            if (result.channels.isEmpty()) {
                showPlaylistError(result.error)
            } else {
                applyChannelList(result.channels)
                val start = pickStartIndex()
                if (start >= 0) playChannel(start, showOsd = false)
            }
        }
    }

    private fun applyChannelList(list: List<Channel>) {
        channels.clear()
        channels.addAll(list)
        rebuildCategories()
        refreshDrawerCount()
    }

    private fun rebuildCategories() {
        val fixedOrder = listOf(
            "지상파·KBS", "교육·어린이", "지역방송", "보도·공공·경제",
            "종합·문화·기타", "종교", "홈쇼핑"
        )
        val present = channels.map { it.group }
            .filter { it.isNotBlank() && it != CATEGORY_ALL }
            .distinct()

        categories.clear()
        categories.add(CATEGORY_ALL)
        for (g in fixedOrder) if (present.contains(g)) categories.add(g)
        for (g in present) if (!categories.contains(g)) categories.add(g)

        if (!categories.contains(currentCategory)) currentCategory = CATEGORY_ALL
        categoryAdapter.selected = currentCategory
        categoryAdapter.items = categories.toList()
    }

    private fun refreshDrawerCount() {
        drawerCount.text = getString(R.string.drawer_count, channels.size)
    }

    private fun pickStartIndex(): Int {
        if (channels.isEmpty()) return -1
        if (!prefs.autoplayLast) return 0
        val lastUrl = prefs.lastChannelUrl
        if (!lastUrl.isNullOrBlank()) {
            val byUrl = channels.indexOfFirst { it.url == lastUrl }
            if (byUrl >= 0) return byUrl
        }
        val lastName = prefs.lastChannelName
        if (!lastName.isNullOrBlank()) {
            val byName = channels.indexOfFirst { it.name == lastName }
            if (byName >= 0) return byName
        }
        return 0
    }

    /** 앱 시작 시 캐시로 먼저 재생한 뒤, 네트워크 목록으로 조용히 갱신 (시청 방해 없음). */
    private fun refreshInBackground() {
        PlaylistStore.load(this, prefs.playlistUrl) { result ->
            if (isFinishing || isDestroyed) return@load
            if (result.channels.isEmpty() || result.fromCache) return@load

            val prevName = channels.getOrNull(currentIndex)?.name
            val prevUrl = channels.getOrNull(currentIndex)?.url
            applyChannelList(result.channels)

            val idx = when {
                !prevUrl.isNullOrBlank() -> {
                    val byUrl = channels.indexOfFirst { it.url == prevUrl }
                    if (byUrl >= 0) byUrl
                    else if (!prevName.isNullOrBlank()) channels.indexOfFirst { it.name == prevName }
                    else -1
                }
                !prevName.isNullOrBlank() -> channels.indexOfFirst { it.name == prevName }
                else -> -1
            }
            if (idx >= 0) {
                currentIndex = idx
                channelAdapter.activeIndex = idx
            }
            if (drawerOpen) {
                categoryAdapter.selected = currentCategory
                categoryAdapter.notifyDataSetChanged()
                applyFilter()
            }
        }
    }

    /** 설정 대화상자의 "지금 새로고침" 또는 URL 변경 저장 시: 네트워크에서 새로 받아 현재 채널을 다시 시작. */
    private fun manualRefresh() {
        showOsdMessage(getString(R.string.osd_refreshing))
        PlaylistStore.load(this, prefs.playlistUrl) { result ->
            if (isFinishing || isDestroyed) return@load

            if (result.channels.isEmpty() || result.fromCache) {
                showOsdMessage(getString(R.string.osd_refresh_failed, result.error ?: "unknown"))
                if (channels.isEmpty()) showPlaylistError(result.error)
                return@load
            }

            val prevName = channels.getOrNull(currentIndex)?.name
            applyChannelList(result.channels)
            val idx = if (!prevName.isNullOrBlank()) channels.indexOfFirst { it.name == prevName } else -1
            val target = if (idx >= 0) idx else pickStartIndex()
            if (target >= 0) playChannel(target, showOsd = true)
            showOsdMessage(getString(R.string.osd_refreshed, channels.size))
        }
    }

    // ------------------------------------------------------------------
    // 재생
    // ------------------------------------------------------------------

    private fun playChannel(index: Int, showOsd: Boolean, resetRetries: Boolean = true) {
        if (index !in channels.indices) return
        handler.removeCallbacks(retryRunnable)
        if (resetRetries) autoRetries = 0

        currentIndex = index
        channelAdapter.activeIndex = index
        val ch = channels[index]
        prefs.lastChannelName = ch.name
        prefs.lastChannelUrl = ch.url

        hideError()
        showBuffering(true, getString(R.string.connecting, ch.name))

        // 채널별 User-Agent / Referer 헤더를 적용한 HTTP 데이터 소스
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(ch.userAgent?.takeIf { it.isNotBlank() } ?: DEFAULT_PLAYER_USER_AGENT)
            .setConnectTimeoutMs(CONNECT_TIMEOUT_MS)
            .setReadTimeoutMs(READ_TIMEOUT_MS)
            .setAllowCrossProtocolRedirects(true)

        val headers = HashMap<String, String>()
        val referer = ch.referer
        if (!referer.isNullOrBlank()) {
            headers["Referer"] = referer
            val uri = Uri.parse(referer)
            if (!uri.scheme.isNullOrBlank() && !uri.host.isNullOrBlank()) {
                headers["Origin"] = "${uri.scheme}://${uri.host}"
            }
        }
        if (headers.isNotEmpty()) httpFactory.setDefaultRequestProperties(headers)

        val mediaItem = MediaItem.Builder()
            .setUri(ch.url)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(ch.name).build())
            .build()

        val source: MediaSource = if (isHlsUrl(ch.url)) {
            HlsMediaSource.Factory(httpFactory)
                .setAllowChunklessPreparation(true)
                .createMediaSource(mediaItem)
        } else {
            ProgressiveMediaSource.Factory(httpFactory).createMediaSource(mediaItem)
        }

        player.setMediaSource(source)
        player.prepare()
        player.playWhenReady = true

        if (drawerOpen) channelAdapter.notifyDataSetChanged()
        if (showOsd) showOsd(index)
    }

    private fun isHlsUrl(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase(Locale.US)
        return path.contains(".m3u8") || path.endsWith(".m3u")
    }

    private fun scheduleAutoRetry() {
        if (currentIndex !in channels.indices) return
        autoRetries++
        if (autoRetries > MAX_AUTO_RETRIES) {
            showStreamError(null)
            return
        }
        handler.removeCallbacks(retryRunnable)
        handler.postDelayed(retryRunnable, 1200L * autoRetries)
    }

    private fun retryCurrentChannel() {
        handler.removeCallbacks(retryRunnable)
        autoRetries = 0
        if (currentIndex in channels.indices && channels.isNotEmpty()) {
            playChannel(currentIndex, showOsd = false)
        } else {
            hideError()
            loadFromNetworkFirst()
        }
    }

    private fun onRetryClicked() {
        retryCurrentChannel()
    }

    private fun togglePlayPause() {
        if (channels.isEmpty() || currentIndex !in channels.indices) return
        if (player.isPlaying) {
            player.playWhenReady = false
            showOsdMessage(getString(R.string.osd_paused))
        } else if (player.playbackState == Player.STATE_IDLE) {
            playChannel(currentIndex, showOsd = false)
        } else {
            player.playWhenReady = true
            showOsdMessage(getString(R.string.osd_playing))
        }
    }

    private fun zap(delta: Int) {
        if (channels.isEmpty()) return
        val size = channels.size
        val base = if (currentIndex in channels.indices) currentIndex else 0
        val next = (base + delta + size) % size
        playChannel(next, showOsd = true)
    }

    // ------------------------------------------------------------------
    // 버퍼링 / 오류 / OSD
    // ------------------------------------------------------------------

    private fun showBuffering(show: Boolean, label: String?) {
        bufferingBox.visibility = if (show) View.VISIBLE else View.GONE
        if (show && label != null) bufferingText.text = label
    }

    private fun showStreamError(error: PlaybackException?) {
        showBuffering(false, null)
        errorVisible = true
        errorTitle.text = getString(R.string.error_title)
        val chName = channels.getOrNull(currentIndex)?.name ?: getString(R.string.app_name)
        val cause = error?.cause
        val code = when {
            cause is HttpDataSource.InvalidResponseCodeException -> "HTTP ${cause.responseCode}"
            error != null -> error.errorCodeName
            else -> "stream ended"
        }
        errorDetail.text = getString(R.string.error_detail, chName, code)
        errorOverlay.visibility = View.VISIBLE
        if (!drawerOpen) retryButton.requestFocus()
    }

    private fun showPlaylistError(error: String?) {
        showBuffering(false, null)
        errorVisible = true
        errorTitle.text = getString(R.string.error_playlist_title)
        errorDetail.text = getString(R.string.error_playlist_detail, error ?: "unknown")
        errorOverlay.visibility = View.VISIBLE
        if (!drawerOpen) retryButton.requestFocus()
    }

    private fun hideError() {
        if (!errorVisible) return
        errorVisible = false
        errorOverlay.visibility = View.GONE
        if (!drawerOpen) root.requestFocus()
    }

    private fun showOsd(index: Int) {
        val ch = channels.getOrNull(index) ?: return
        osdNumber.visibility = View.VISIBLE
        osdGroup.visibility = View.VISIBLE
        osdNumber.text = String.format(Locale.US, "%02d", index + 1)
        osdName.text = ch.name
        osdGroup.text = ch.group
        osdBox.visibility = View.VISIBLE
        handler.removeCallbacks(hideOsdRunnable)
        handler.postDelayed(hideOsdRunnable, OSD_DURATION_MS)
    }

    private fun showOsdMessage(message: String) {
        osdNumber.visibility = View.GONE
        osdGroup.visibility = View.GONE
        osdName.text = message
        osdBox.visibility = View.VISIBLE
        handler.removeCallbacks(hideOsdRunnable)
        handler.postDelayed(hideOsdRunnable, OSD_DURATION_MS + 500L)
    }

    // ------------------------------------------------------------------
    // 채널 드로어
    // ------------------------------------------------------------------

    private fun openDrawer() {
        if (drawerOpen) return
        drawerOpen = true
        drawerPanel.visibility = View.VISIBLE
        refreshDrawerCount()

        categoryAdapter.selected = currentCategory
        categoryAdapter.notifyDataSetChanged()
        applyFilter()

        val pos = channelAdapter.positionOf(currentIndex).let { if (it >= 0) it else 0 }
        focusChannelItem(pos)
    }

    private fun closeDrawer() {
        if (!drawerOpen) return
        drawerOpen = false
        drawerPanel.visibility = View.GONE
        root.requestFocus()
    }

    private fun applyFilter() {
        val filtered = ArrayList<ChannelAdapter.Item>()
        for (i in channels.indices) {
            val ch = channels[i]
            if (currentCategory == CATEGORY_ALL || ch.group == currentCategory) {
                filtered.add(ChannelAdapter.Item(ch, i))
            }
        }
        channelAdapter.activeIndex = currentIndex
        channelAdapter.items = filtered
    }

    private fun onCategorySelected(category: String) {
        if (currentCategory != category) {
            currentCategory = category
            categoryAdapter.selected = category
            categoryAdapter.notifyDataSetChanged()
            applyFilter()
        }
        focusChannelItem(0)
    }

    private fun onChannelSelected(index: Int) {
        if (index !in channels.indices) return
        closeDrawer()
        if (index == currentIndex && player.playbackState == Player.STATE_READY) {
            showOsd(index)
        } else {
            playChannel(index, showOsd = true)
        }
    }

    private fun focusChannelItem(position: Int) {
        if (position < 0 || position >= channelAdapter.itemCount) return
        channelList.scrollToPosition(position)
        requestItemFocus(position, 0)
    }

    private fun requestItemFocus(position: Int, attempt: Int) {
        channelList.post {
            if (!drawerOpen || position >= channelAdapter.itemCount) return@post
            val holder = channelList.findViewHolderForAdapterPosition(position)
            if (holder != null) {
                holder.itemView.requestFocus()
            } else if (attempt < 8) {
                requestItemFocus(position, attempt + 1)
            }
        }
    }

    // ------------------------------------------------------------------
    // 설정 대화상자
    // ------------------------------------------------------------------

    private fun showSettings() {
        if (settingsDialog?.isShowing == true) return

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(R.layout.dialog_settings)
        dialog.setCanceledOnTouchOutside(true)

        val urlInput = dialog.findViewById<EditText>(R.id.urlInput)
        val autoplayCheck = dialog.findViewById<CheckBox>(R.id.autoplayCheck)
        val statusText = dialog.findViewById<TextView>(R.id.settingsStatus)
        val restoreButton = dialog.findViewById<Button>(R.id.restoreDefaultButton)
        val refreshButton = dialog.findViewById<Button>(R.id.refreshNowButton)
        val closeButton = dialog.findViewById<Button>(R.id.closeButton)
        val saveButton = dialog.findViewById<Button>(R.id.saveButton)

        urlInput.setText(prefs.playlistUrl)
        autoplayCheck.isChecked = prefs.autoplayLast
        statusText.text = getString(R.string.settings_status_current, channels.size)

        restoreButton.setOnClickListener {
            urlInput.setText(PlaylistStore.DEFAULT_URL)
            urlInput.setSelection(urlInput.text.length)
            statusText.text = getString(R.string.settings_restored)
        }
        closeButton.setOnClickListener { dialog.dismiss() }
        saveButton.setOnClickListener {
            val newUrl = urlInput.text.toString().trim()
            if (newUrl.isEmpty()) {
                statusText.text = getString(R.string.settings_url_required)
                return@setOnClickListener
            }
            val changed = newUrl != prefs.playlistUrl
            prefs.playlistUrl = newUrl
            prefs.autoplayLast = autoplayCheck.isChecked
            dialog.dismiss()
            if (changed) {
                manualRefresh()
            } else {
                showOsdMessage(getString(R.string.settings_saved_same))
            }
        }
        refreshButton.setOnClickListener {
            val newUrl = urlInput.text.toString().trim()
            if (newUrl.isEmpty()) {
                statusText.text = getString(R.string.settings_url_required)
                return@setOnClickListener
            }
            prefs.playlistUrl = newUrl
            prefs.autoplayLast = autoplayCheck.isChecked
            dialog.dismiss()
            manualRefresh()
        }

        dialog.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val width = minOf((resources.displayMetrics.widthPixels * 0.92f).toInt(), dp(640))
            w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
            w.setGravity(Gravity.CENTER)
        }
        dialog.setOnDismissListener {
            if (settingsDialog === dialog) settingsDialog = null
            if (!drawerOpen && !errorVisible) root.requestFocus()
        }
        settingsDialog = dialog
        dialog.show()
        urlInput.requestFocus()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    // ------------------------------------------------------------------
    // 리모컨 키 처리
    // ------------------------------------------------------------------

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BUTTON_A -> {
                if (!drawerOpen) {
                    if (errorVisible) {
                        if (event.repeatCount == 0) retryCurrentChannel()
                        return true
                    }
                    if (event.repeatCount == 0) {
                        okDown = true
                        okLongPressed = false
                        event.startTracking()
                    }
                    return true
                }
            }

            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (!drawerOpen) {
                    openDrawer()
                    return true
                }
            }

            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (drawerOpen) {
                    closeDrawer()
                    return true
                }
            }

            KeyEvent.KEYCODE_DPAD_UP -> {
                if (!drawerOpen) {
                    zap(-1)
                    return true
                }
            }

            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (!drawerOpen) {
                    zap(1)
                    return true
                }
            }

            KeyEvent.KEYCODE_CHANNEL_UP -> {
                zap(1)
                return true
            }

            KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                zap(-1)
                return true
            }

            KeyEvent.KEYCODE_MENU,
            KeyEvent.KEYCODE_SETTINGS -> {
                showSettings()
                return true
            }

            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_SPACE -> {
                togglePlayPause()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyLongPress(keyCode: Int, event: KeyEvent): Boolean {
        if (isOkKey(keyCode) && !drawerOpen && !errorVisible) {
            okDown = false
            okLongPressed = true
            showSettings()
            return true
        }
        return super.onKeyLongPress(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (isOkKey(keyCode) && okDown) {
            okDown = false
            if (!okLongPressed && !drawerOpen && !errorVisible) {
                openDrawer()
            }
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun isOkKey(keyCode: Int): Boolean {
        return keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
            keyCode == KeyEvent.KEYCODE_ENTER ||
            keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER ||
            keyCode == KeyEvent.KEYCODE_BUTTON_A
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        when {
            settingsDialog?.isShowing == true -> settingsDialog?.dismiss()
            drawerOpen -> closeDrawer()
            else -> super.onBackPressed()
        }
    }

    // ------------------------------------------------------------------
    // 생명주기
    // ------------------------------------------------------------------

    override fun onStart() {
        super.onStart()
        if (wasPlayingOnStop) {
            wasPlayingOnStop = false
            player.playWhenReady = true
        }
    }

    override fun onStop() {
        super.onStop()
        wasPlayingOnStop = player.playWhenReady
        player.playWhenReady = false
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        settingsDialog?.dismiss()
        settingsDialog = null
        player.removeListener(playerListener)
        player.release()
        super.onDestroy()
    }

    companion object {
        private const val DEFAULT_PLAYER_USER_AGENT = "VLC/3.0.20 LibVLC/3.0.20"
        private const val MAX_AUTO_RETRIES = 2
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 20_000
        private const val OSD_DURATION_MS = 3_000L
    }
}
