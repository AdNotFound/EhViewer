package com.hippo.ehviewer.client

import android.widget.Toast
import com.hippo.ehviewer.EhApplication
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.ui.MainActivity
import com.hippo.util.launchIO
import com.hippo.util.withUIContext
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Job
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.concurrent.atomic.AtomicInteger

object ProfileSync {
    private val syncToken = AtomicInteger(0)

    @Volatile
    private var syncJob: Job? = null

    @Volatile
    var isSyncing: Boolean = false
        private set

    fun cancel() {
        syncToken.incrementAndGet()
        syncJob?.cancel()
        syncJob = null
        isSyncing = false
    }

    @OptIn(DelicateCoroutinesApi::class)
    fun sync(showToastOnFailure: Boolean = true) {
        if (!EhCookieStore.hasSignedIn()) return
        if (isSyncing) return

        val token = syncToken.incrementAndGet()
        isSyncing = true
        syncJob = launchIO {
            withUIContext {
                (EhApplication.application.topActivity as? MainActivity)?.updateProfile()
            }

            var success = false
            try {
                runCatching {
                    EhEngine.getProfile().run {
                        if (EhCookieStore.hasSignedIn()) {
                            Settings.putDisplayName(displayName)
                            Settings.putAvatar(avatar)
                            success = true
                        }
                    }
                }
                if (!success && EhCookieStore.hasSignedIn()) {
                    val memberId = EhCookieStore.getCookieValue(EhUrl.HOST_E.toHttpUrl(), EhCookieStore.KEY_IPB_MEMBER_ID)
                    if (!memberId.isNullOrEmpty() && Settings.displayName.isNullOrEmpty()) {
                        Settings.putDisplayName(memberId)
                    }
                }
            } finally {
                if (syncToken.get() == token) {
                    isSyncing = false
                }
            }

            if (syncToken.get() == token) {
                withUIContext {
                    (EhApplication.application.topActivity as? MainActivity)?.updateProfile()
                    if (!success && EhCookieStore.hasSignedIn() && showToastOnFailure) {
                        Toast.makeText(
                            EhApplication.application,
                            R.string.sign_in_profile_failed_toast,
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            }
        }
    }
}
