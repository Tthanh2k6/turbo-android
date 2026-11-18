package vn.trungthanh.turboandroid

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.util.Base64
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo

class TurboImeService : InputMethodService() {
    private val commitReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION_COMMIT) {
                Log.w(TAG, "rejected: unexpected action")
                return
            }
            // Sender check is done by the receiver's broadcastPermission (see onCreate): only root/shell/system
            // hold INTERACT_ACROSS_USERS_FULL. getSentFromUid() is -1 for `am broadcast` on Android 16, so it cannot be used.
            try {
                val b64 = intent.getStringExtra("b64")
                if (b64 == null) {
                    Log.w(TAG, "rejected: missing b64")
                    return
                }
                val text = String(Base64.decode(b64, Base64.NO_WRAP), Charsets.UTF_8)
                val connection = currentInputConnection
                if (connection == null) {
                    Log.w(TAG, "no input connection")
                    return
                }
                if (!connection.commitText(text, 1)) {
                    Log.w(TAG, "rejected: commitText failed")
                    return
                }
                if (intent.getBooleanExtra("submit", false)) {
                    val editor = currentInputEditorInfo
                    val fieldAction = (editor?.imeOptions ?: EditorInfo.IME_ACTION_UNSPECIFIED) and
                        EditorInfo.IME_MASK_ACTION
                    val action = when {
                        editor?.actionLabel != null -> editor.actionId
                        fieldAction != EditorInfo.IME_ACTION_NONE &&
                            fieldAction != EditorInfo.IME_ACTION_UNSPECIFIED -> fieldAction
                        else -> EditorInfo.IME_ACTION_DONE
                    }
                    if (!connection.performEditorAction(action)) {
                        Log.w(TAG, "commit ok len=${text.length}; submit failed")
                        return
                    }
                }
                Log.i(TAG, "commit ok len=${text.length}")
            } catch (_: IllegalArgumentException) {
                Log.w(TAG, "rejected: invalid b64")
            } catch (_: RuntimeException) {
                // Do not log the payload or exception message: it may contain input text.
                Log.w(TAG, "rejected: commit failed")
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val filter = IntentFilter(ACTION_COMMIT)
        // A signature|installer permission third-party apps cannot hold; the daemon's `am broadcast` runs as root (uid 0).
        val senderPermission = "android.permission.INTERACT_ACROSS_USERS_FULL"
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(commitReceiver, filter, senderPermission, null, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(commitReceiver, filter, senderPermission, null)
        }
    }

    override fun onCreateInputView(): View = View(this).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0)
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onDestroy() {
        unregisterReceiver(commitReceiver)
        super.onDestroy()
    }

    private companion object {
        const val ACTION_COMMIT = "vn.trungthanh.turboandroid.IME_COMMIT"
        const val TAG = "TurboIme"
    }
}
