package com.ailite.app.feature.settings.data.repository

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import com.ailite.app.core.datastore.preferencesCorruptionHandler
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.toolSafetyDataStore by preferencesDataStore(
    name = "tool_safety_prefs",
    corruptionHandler = preferencesCorruptionHandler
)

/**
 * 持久化两个全局授权开关，默认均关闭。
 *
 * 1. 「禁用安全拦截」（[disableSafetyInterceptionFlow]）：开启后连灾难性 `rm`（删除根目录、
 *    系统关键目录、工作区根目录等）也不再拦截，`Shizuku` 工具也不再逐次弹窗。作用于 AUTO 模式
 *    与「始终允许所有工具调用」开启后的其它模式；PLAN 模式的只读约束始终保留。
 *
 * 2. 「始终允许所有工具调用」（[alwaysAllowAllFlow]）：开启后所有工具调用一律放行，不再弹窗。
 *    保留两条硬护栏：PLAN 模式仍为只读；灾难性删除仍命中内置防护（除非同时开启「禁用安全拦截」）。
 */
@Singleton
class ToolSafetySettingsRepository @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private companion object {
        val DISABLED_KEY = booleanPreferencesKey("disable_safety_interception")
        val ALWAYS_ALLOW_ALL_KEY = booleanPreferencesKey("always_allow_all_tools")
    }

    /** 当前开关流；未设置时回退到 false（默认保留安全拦截）。 */
    val disableSafetyInterceptionFlow: Flow<Boolean> =
        context.toolSafetyDataStore.data.map { it[DISABLED_KEY] ?: false }

    suspend fun setDisableSafetyInterception(disabled: Boolean) {
        context.toolSafetyDataStore.edit { it[DISABLED_KEY] = disabled }
    }

    /** 读取一次当前值（权限评估时用）。 */
    suspend fun isSafetyInterceptionDisabled(): Boolean = disableSafetyInterceptionFlow.first()

    /** 「始终允许所有工具调用」开关流；未设置时回退到 false。 */
    val alwaysAllowAllFlow: Flow<Boolean> =
        context.toolSafetyDataStore.data.map { it[ALWAYS_ALLOW_ALL_KEY] ?: false }

    suspend fun setAlwaysAllowAll(enabled: Boolean) {
        context.toolSafetyDataStore.edit { it[ALWAYS_ALLOW_ALL_KEY] = enabled }
    }

    /** 读取一次当前值（权限评估时用）。 */
    suspend fun isAlwaysAllowAll(): Boolean = alwaysAllowAllFlow.first()
}
