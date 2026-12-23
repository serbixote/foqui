package com.example.foqui

import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine

class MainActivity : FlutterActivity() {
    override fun onResume() {
        super.onResume()
        FocusAppState.mainResumed = true
        FocusBlockGuard.sync(this)
    }

    override fun onPause() {
        FocusAppState.mainResumed = false
        super.onPause()
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        FocusShieldPlugin.register(flutterEngine.dartExecutor.binaryMessenger, this)
        SessionSignalsPlugin.register(flutterEngine.dartExecutor.binaryMessenger, this)
    }

    override fun cleanUpFlutterEngine(flutterEngine: FlutterEngine) {
        FocusShieldPlugin.detach()
        super.cleanUpFlutterEngine(flutterEngine)
    }
}
