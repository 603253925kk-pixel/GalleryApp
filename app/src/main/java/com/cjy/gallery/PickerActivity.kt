package com.cjy.gallery

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import com.cjy.gallery.ui.GalleryApp

/**
 * Media picker entry point for other apps (ACTION_PICK /
 * ACTION_GET_CONTENT via startActivityForResult).
 *
 * Kept separate from MainActivity (singleTask): a for-result call
 * landing on a singleTask activity in another task can lose its
 * result, and the pick flow's finish() would close the user's main
 * gallery. This standard-launchMode activity joins the caller's
 * task, hosts the same gallery UI in pick mode, and finishes
 * without touching the main task.
 */
class PickerActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.cjy.gallery.data.CrashLog.install(this)
        enableEdgeToEdge()
        setContent {
            GalleryApp(intentTick = 0)
        }
    }
}
