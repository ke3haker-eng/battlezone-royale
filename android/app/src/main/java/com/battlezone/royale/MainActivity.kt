package com.battlezone.royale

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.ViewGroup
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.webkit.ServiceWorkerClientCompat
import androidx.webkit.ServiceWorkerControllerCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewFeature
import com.battlezone.royale.bridge.AndroidBridge
import com.battlezone.royale.ui.theme.BattlezoneTheme

class MainActivity : ComponentActivity() {

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var webViewRef: WebView? = null

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        val results: Array<Uri>? = when {
            result.resultCode != RESULT_OK || data == null -> null
            data.clipData != null -> Array(data.clipData!!.itemCount) { i ->
                data.clipData!!.getItemAt(i).uri
            }
            data.data != null -> arrayOf(data.data!!)
            else -> null
        }
        filePathCallback?.onReceiveValue(results)
        filePathCallback = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        hideSystemBars()

        val prefs = getSharedPreferences("battlezone_prefs", Context.MODE_PRIVATE)
        val lastVersion = prefs.getInt("last_version_code", -1)
        val shouldClearCache = lastVersion != BuildConfig.VERSION_CODE
        if (shouldClearCache) {
            prefs.edit().putInt("last_version_code", BuildConfig.VERSION_CODE).apply()
            clearServiceWorkerCache()
        }

        setContent {
            var lang by remember { mutableStateOf(prefs.getString("app_lang", "ar") ?: "ar") }
            var themeMode by remember { mutableStateOf(prefs.getString("app_theme", "system") ?: "system") }
            var onboarded by remember { mutableStateOf(prefs.getBoolean("onboarded", false)) }
            var showHiddenSettings by remember { mutableStateOf(false) }

            val layoutDir = if (lang == "ar") LayoutDirection.Rtl else LayoutDirection.Ltr

            CompositionLocalProvider(LocalLayoutDirection provides layoutDir) {
                BattlezoneTheme(themeMode = themeMode) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        if (!onboarded) {
                            OnboardingScreen(
                                lang = lang,
                                onComplete = {
                                    prefs.edit().putBoolean("onboarded", true).apply()
                                    onboarded = true
                                }
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(Unit) {
                                        detectTapGestures(
                                            onDoubleTap = { /* reserved */ }
                                        )
                                    }
                            ) {
                                GameWebView(
                                    shouldClearCache = shouldClearCache,
                                    lang = lang,
                                    themeMode = themeMode
                                )

                                // Hidden native settings trigger: long-press top-center logo area (no floating button)
                                HiddenSettingsTrigger(
                                    onTrigger = { showHiddenSettings = true },
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .size(width = 140.dp, height = 36.dp)
                                )
                            }
                        }

                        if (showHiddenSettings) {
                            HiddenSettingsDialog(
                                lang = lang,
                                themeMode = themeMode,
                                onLangChange = { newLang ->
                                    lang = newLang
                                    prefs.edit().putString("app_lang", newLang).apply()
                                    webViewRef?.evaluateJavascript("window.setAppConfig('$newLang', null)", null)
                                },
                                onThemeChange = { newTheme ->
                                    themeMode = newTheme
                                    prefs.edit().putString("app_theme", newTheme).apply()
                                    val jsTheme = if (newTheme == "light") "light" else "dark"
                                    webViewRef?.evaluateJavascript("window.setAppConfig(null, '$jsTheme')", null)
                                },
                                onClearCache = {
                                    webViewRef?.clearCache(true)
                                    clearServiceWorkerCache()
                                },
                                onDismiss = { showHiddenSettings = false }
                            )
                        }
                    }
                }
            }
        }
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun clearServiceWorkerCache() {
        try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE)) {
                ServiceWorkerControllerCompat.getInstance().setServiceWorkerClient(
                    object : ServiceWorkerClientCompat() {
                        override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? = null
                    }
                )
            }
            WebStorage.getInstance().deleteAllData()
        } catch (_: Exception) {
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Composable
    private fun GameWebView(shouldClearCache: Boolean, lang: String, themeMode: String) {
        val context = LocalContext.current
        val assetLoader = remember {
            WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
                .build()
        }

        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    if (shouldClearCache) {
                        clearCache(true)
                    }
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        allowFileAccess = false
                        allowContentAccess = true
                        mediaPlaybackRequiresUserGesture = false
                        cacheMode = WebSettings.LOAD_DEFAULT
                    }
                    addJavascriptInterface(AndroidBridge(ctx), "AndroidBridge")
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest
                        ): WebResourceResponse? {
                            return assetLoader.shouldInterceptRequest(request.url)
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            val jsTheme = if (themeMode == "light") "light" else "dark"
                            view?.evaluateJavascript("window.setAppConfig('$lang', '$jsTheme')", null)
                        }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onPermissionRequest(request: PermissionRequest?) {
                            request?.grant(request.resources)
                        }

                        override fun onShowFileChooser(
                            webView: WebView?,
                            filePathCallback: ValueCallback<Array<Uri>>?,
                            fileChooserParams: FileChooserParams?
                        ): Boolean {
                            this@MainActivity.filePathCallback?.onReceiveValue(null)
                            this@MainActivity.filePathCallback = filePathCallback
                            val intent = fileChooserParams?.createIntent()?.apply {
                                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                            } ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                                type = "*/*"
                                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                            }
                            fileChooserLauncher.launch(intent)
                            return true
                        }
                    }
                    loadUrl("https://appassets.androidplatform.net/assets/web/index.html")
                    webViewRef = this
                }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HiddenSettingsTrigger(onTrigger: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.combinedClickable(
            onClick = {},
            onLongClick = onTrigger
        )
    )
}

@Composable
fun OnboardingScreen(lang: String, onComplete: () -> Unit) {
    val context = LocalContext.current
    val isAr = lang == "ar"

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        onComplete()
    }

    val permissionsToRequest = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
                add(Manifest.permission.READ_MEDIA_IMAGES)
                add(Manifest.permission.READ_MEDIA_VIDEO)
            } else {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
            add(Manifest.permission.CAMERA)
            add(Manifest.permission.RECORD_AUDIO)
        }.toTypedArray()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = if (isAr) "مرحباً بك في صراع البقاء" else "Welcome to Battlezone Royale",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = if (isAr)
                "لعبة باتل رويال أوفلاين 100%. يرجى منح الأذونات الاختيارية لتجربة كاملة (الإشعارات، الصوت، الكاميرا، والملفات)."
            else
                "100% Offline Battle Royale. Please grant optional permissions for notifications, audio, camera, and files.",
            style = MaterialTheme.typography.bodyMedium
        )
        Spacer(modifier = Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(
                onClick = {
                    val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                    if (!pm.isIgnoringBatteryOptimizations(context.packageName)) {
                        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                            data = Uri.parse("package:${context.packageName}")
                        }
                        try { context.startActivity(intent) } catch (_: Exception) {}
                    }
                }
            ) {
                Text(if (isAr) "استثناء البطارية" else "Battery Exemption")
            }
            Button(onClick = { permLauncher.launch(permissionsToRequest) }) {
                Text(if (isAr) "ابدأ اللعب الآن" else "Grant & Play")
            }
        }
    }
}

@Composable
fun HiddenSettingsDialog(
    lang: String,
    themeMode: String,
    onLangChange: (String) -> Unit,
    onThemeChange: (String) -> Unit,
    onClearCache: () -> Unit,
    onDismiss: () -> Unit
) {
    val isAr = lang == "ar"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isAr) "الإعدادات المتقدمة" else "Native Settings") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (isAr) "اللغة:" else "Language:", fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = lang == "ar", onClick = { onLangChange("ar") }, label = { Text("العربية RTL") })
                    FilterChip(selected = lang == "en", onClick = { onLangChange("en") }, label = { Text("English LTR") })
                }
                Text(if (isAr) "المظهر:" else "Theme:", fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = themeMode == "system", onClick = { onThemeChange("system") }, label = { Text("System") })
                    FilterChip(selected = themeMode == "dark", onClick = { onThemeChange("dark") }, label = { Text("Dark") })
                    FilterChip(selected = themeMode == "light", onClick = { onThemeChange("light") }, label = { Text("Light") })
                }
                OutlinedButton(onClick = onClearCache) {
                    Text(if (isAr) "مسح كاش WebView" else "Clear WebView Cache")
                }
                Text("v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.labelSmall)
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text(if (isAr) "إغلاق" else "Close")
            }
        }
    )
}
