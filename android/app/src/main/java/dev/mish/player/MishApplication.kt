package dev.mish.player

import android.app.Application
import dev.mish.player.data.ProfileStore
import dev.mish.player.data.SettingsStore
import dev.mish.player.data.ThemeStore
import dev.mish.player.net.LastFm

class MishApplication : Application() {
    lateinit var settings: SettingsStore
        private set
    lateinit var themeStore: ThemeStore
        private set
    lateinit var profileStore: ProfileStore
        private set

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        themeStore = ThemeStore(this)
        profileStore = ProfileStore(this)
        LastFm.init(this)
    }
}
