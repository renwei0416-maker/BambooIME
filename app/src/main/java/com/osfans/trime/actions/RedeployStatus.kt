/*
 * SPDX-FileCopyrightText: 2026 BambooIME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.actions

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 部署状态只用于界面提示。
 *
 * 真实部署仍由 [SchemaRedeploy] 的后台任务在进程内完成；界面销毁/重建不影响任务与状态，
 * 重建后的设置页/输入法界面重新订阅 [phase] 即可立即恢复“正在部署”的提示。
 */
object RedeployStatus {
    enum class Phase {
        IDLE,
        DEPLOYING,
        DONE,
        FAILED,
    }

    private val _phase = MutableStateFlow(Phase.IDLE)
    val phase: StateFlow<Phase> = _phase.asStateFlow()

    internal fun begin() {
        _phase.value = Phase.DEPLOYING
    }

    internal fun finish(deployed: Boolean) {
        _phase.value = if (deployed) Phase.DONE else Phase.FAILED
    }

    /** 只清理自己展示过的终态，避免旧的延迟把新一轮“正在部署”清掉。 */
    fun dismiss(terminal: Phase) {
        if (terminal == Phase.DONE || terminal == Phase.FAILED) {
            _phase.compareAndSet(terminal, Phase.IDLE)
        }
    }
}
