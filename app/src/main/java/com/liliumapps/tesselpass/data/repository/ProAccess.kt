package com.liliumapps.tesselpass.data.repository

import com.liliumapps.tesselpass.BuildConfig
import com.liliumapps.tesselpass.domain.Limits
import com.liliumapps.tesselpass.domain.ProFeature
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Whether this install has Tessel Pass Pro.
 *
 * Pro is unlocked offline by installing the separate `com.liliumapps.tesselpass.pro` unlocker app
 * (verified by signing certificate in [ProUnlocker]), so neither app ever needs internet access.
 * Debug-key builds (`BuildConfig.DEV_CHANNEL`) also have a developer switch in Settings.
 * Every feature checks [has] or [limits] through this class.
 */
@Singleton
class ProAccess @Inject constructor(
    private val settings: SettingsRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val unlockerInstalled = MutableStateFlow(ProUnlocker.isInstalledAndVerified(settings.appContext))

    val isPro: StateFlow<Boolean> = combine(settings.settings, unlockerInstalled) { appSettings, unlocked ->
        isPro(debugPro = appSettings.debugPro, unlockerInstalled = unlocked)
    }.stateIn(scope, SharingStarted.Eagerly, unlockerInstalled.value)

    val limits: Flow<Limits> = isPro.map(Limits::of)

    /** Re-checks whether the Pro unlocker app is installed (e.g. when returning to the app). */
    fun refresh() {
        unlockerInstalled.value = ProUnlocker.isInstalledAndVerified(settings.appContext)
    }

    /** Whether [feature] is available right now. */
    fun has(@Suppress("UNUSED_PARAMETER") feature: ProFeature): Boolean = isPro.value

    fun currentLimits(): Limits = Limits.of(isPro.value)

    /** Debug-key builds only: the developer switch. */
    suspend fun setDebugPro(value: Boolean) {
        if (BuildConfig.DEV_CHANNEL) settings.setDebugPro(value)
    }

    /** Whether the developer switch exists in this build. */
    val canToggle: Boolean get() = BuildConfig.DEV_CHANNEL

    companion object {
        /**
         * Whether Pro is on, from the stored settings and Pro unlocker state. Also used by
         * [SettingsRepository] to show a Pro accent only with Pro, since it can't depend on this class.
         */
        fun isPro(debugPro: Boolean, unlockerInstalled: Boolean = false): Boolean =
            unlockerInstalled || (BuildConfig.DEV_CHANNEL && debugPro)
    }
}
