package com.unofficial.unlimcloud

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat

class MainActivity : ComponentActivity() {

    private var blackCover: android.view.View? = null

    // রিসেন্টসে সাদার বদলে কালো দেখানোর জন্য (স্ক্রিনশট ব্লক চালু থাকলে)
    override fun onPause() {
        if (Security.blockScreenshots && blackCover == null) {
            window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.BLACK))
            blackCover = android.view.View(this).apply { setBackgroundColor(android.graphics.Color.BLACK) }
            addContentView(blackCover, android.view.ViewGroup.LayoutParams(-1, -1))
        }
        super.onPause()
    }

    override fun onStart() { super.onStart(); Ads.onStart(this) }
    override fun onStop() { super.onStop(); Ads.onStop() }

    override fun onResume() {
        super.onResume()
        AutoUpload.refresh(force = false)   // হালকা: শুধু শেষ চেকপয়েন্টের পরের ফাইল
        blackCover?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        blackCover = null
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.WHITE))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // সিস্টেম বারের পেছনেও ব্যাকগ্রাউন্ড আঁকার জন্য edge-to-edge
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }

        Appearance.init(applicationContext)
        Ads.start(this)
        TdManager.init(applicationContext)
        LocalIndex.init(applicationContext)
        AutoUpload.init(applicationContext)

        // প্রয়োজনীয় অনুমতি: Android 9-এ Downloads-এ লেখা, Android 13+ এ নোটিফিকেশন
        val needed = ArrayList<String>()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (needed.isNotEmpty()) requestPermissions(needed.toTypedArray(), 1)

        // অন্য অ্যাপ থেকে Share করে খোলা হলে ফাইলগুলো জমা রাখা হয় (ঘোরালে আবার নয়)
        if (savedInstanceState == null) ShareInbox.handle(intent)

        setContent {
            AppRoot {
                // প্রথমবার আনলকের আগে ভেতরের কিছুই তৈরি হয় না
                var opened by remember { mutableStateOf(false) }
                if (!Security.locked) opened = true
                if (opened) Root()
                if (Security.locked) LockOverlay()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        ShareInbox.handle(intent)
    }

    @Composable
    private fun Root() {
        val auth by TdManager.auth.collectAsState()
        var targetFolder by rememberSaveable { mutableStateOf("") }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            uris.forEach {
                // অ্যাপ বন্ধ হলেও যেন ফাইলটি আবার পড়া যায়
                try { contentResolver.takePersistableUriPermission(it, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
                TdManager.upload(contentResolver, it, targetFolder)
            }
        }

        when (auth) {
            Auth.NeedCredentials -> Box(Modifier.statusBarsPadding()) { SetupScreen() }
            Auth.Starting -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            Auth.WaitPhone, Auth.WaitCode, Auth.WaitPassword, Auth.Unsupported -> Box(Modifier.statusBarsPadding()) { AuthScreen(auth) }
            Auth.Ready -> {
                MainShell(onPick = { folder ->
                    targetFolder = folder
                    picker.launch(arrayOf("*/*"))
                })
            }
        }
    }
}
