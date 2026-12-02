package com.github.avbox.osc.util

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

object FollowReminderSettingsState {

    private const val KEY_ALIGN_TMDB = "follow_reminder_align_tmdb"
    private const val KEY_SKIP_CAUGHT_UP = "follow_reminder_skip_caught_up"

    private var alignTmdbValue by mutableStateOf(KV.get(KEY_ALIGN_TMDB, false))
    private var skipCaughtUpValue by mutableStateOf(KV.get(KEY_SKIP_CAUGHT_UP, false))

    var alignToTmdbAirDate: Boolean
        get() = alignTmdbValue
        set(value) {
            KV.put(KEY_ALIGN_TMDB, value)
            alignTmdbValue = value
        }

    var skipCaughtUp: Boolean
        get() = skipCaughtUpValue
        set(value) {
            KV.put(KEY_SKIP_CAUGHT_UP, value)
            skipCaughtUpValue = value
        }
}
