# 面板窗口的「保持」与「返回」逻辑链

本文描述 `BoardWindowManager` 的窗口切换规则、返回栈语义、以及所有已知的边界场景。
改这块代码前请先读完「状态机」与「场景矩阵」两节，并在改完后按「验收清单」逐条手动验证。

## 1. 术语

| 术语 | 含义 |
| --- | --- |
| 根窗口 | `KeyboardWindow`。输入法的常驻底层，任何「返回」在栈空时都落到它。 |
| 面板 | 非键盘的 `BoardWindow`：`KeyPanelWindow`（键盘与方案）、`HandwritingWindow`（手写）、`OcrWindow`（拍照识字）、`AiPanelWindow`（功能模式）、`SwitchOptionWindow`、`LiquidWindow`（符号/液态）、`ClipboardWindow`（剪贴板）、`SegmentsWindow`（分词）… |
| 常驻窗 | 实现 `ResidentWindow` 的面板：视图被 `cachedResidentWindows` 缓存，重入时复用同一个 View，**不重建**。 |
| 终端动作 | 上屏/粘贴/复制/锁定提交后自动关闭面板的动作。它们直接 `attachWindow(KeyboardWindow)`，并把返回栈清空。 |
| 返回动作 | 用户点面板的「←」或再次按同一个面板的入口 token。语义是「回到上一层」。 |

## 2. 数据结构

```kotlin
private var currentWindow: BoardWindow? = null      // 当前挂着的窗口
private var currentView: View? = null               // 当前挂着的视图
private val backStack = ArrayDeque<BoardWindow>()   // 返回栈，栈底最早进入的面板
private var returningBack = false                   // 「正在执行返回」标志，防止返回时再压栈
private const val MAX_BACK_STACK = 16               // 栈深上限，防泄漏
```

不变量：

1. `currentWindow == null` 表示输入视图刚创建、还没挂任何窗口。
2. 栈里**不含** `KeyboardWindow`（键盘是根，不进栈）。
3. 栈里**不含** `currentWindow`（当前窗口不算「上一层」）。
4. 栈里同一窗口最多出现一次（重复进入同一面板不会重复压栈）。
5. `returningBack == true` 期间，`attachWindow` 不压栈。

## 3. attachWindow(window) 决策流程

```
if (window === currentWindow) return              // 幂等：重复挂载会重建视图并重置面板内部状态
if (!returningBack) {
    cur = currentWindow
    if (cur != null && cur !== window && cur !is KeyboardWindow) {
        if (backStack.lastOrNull() !== cur) backStack.addLast(cur)
        while (backStack.size > MAX_BACK_STACK) backStack.removeFirst()
    }
    if (window is KeyboardWindow) backStack.clear()   // 回键盘 = 一次完整的「回到底」，清栈
}
…原有挂载流程（取视图 / 动画 / detach 旧窗 / attach 新窗 / 广播 / emitHeight）…
```

要点：

- **压栈发生在真正切换之前**，所以栈里记录的是「我离开时的那个面板」。
- 回键盘清栈是硬规则：`KeyboardWindow` 是根，任何路径回到它都视为一轮结束。
- 终端动作（粘贴后关闭、符号上屏后关闭）都走 `attachWindow(KeyboardWindow)`，因此自动清栈，不需要单独处理。

## 4. backToPrevious() 决策流程

```
while (backStack.isNotEmpty()) {
    target = backStack.removeLast()
    if (target === currentWindow) continue           // 脏数据：跳过
    returningBack = true
    ok = runCatching { attachWindow(target) }.isSuccess
    returningBack = false
    if (ok) return true                              // 成功回到上一层
    // 失败（面板已销毁/视图建不出来）则继续弹下一个
}
// 栈空：回键盘，行为与旧代码完全一致
returningBack = true
ok = runCatching { attachWindow(KeyboardWindow) }.isSuccess
returningBack = false
return !ok   // false 表示「已经回到根，没有上一层了」
```

三个安全性质：

1. **栈空时行为不变**：等价于旧的 `attachWindow(KeyboardWindow)`，所以把旧返回点换成 `backToPrevious()` 不会让老路径退化。
2. **失败不会卡死**：某一层挂不上就继续往下弹，最终一定落到键盘。
3. **不会无限增长**：`MAX_BACK_STACK` + `KeyboardWindow` 清栈 + 同一窗口去重。

## 5. 状态机

```
                ┌──────────────────────────── 返回（栈空）/ 终端动作 ────────────────────────────┐
                ▼                                                                              │
        ┌───────────────┐   点面板入口 1    ┌──────────┐   点面板里的入口 2   ┌──────────┐        │
        │ KeyboardWindow│ ───────────────▶ │ 面板 A    │ ─────────────────▶ │ 面板 B    │        │
        │   （根，栈空） │                  │ stack=[ ] │                    │ stack=[A]│        │
        └───────────────┘ ◀─────────────── └──────────┘ ◀───────────────── └──────────┘        │
                ▲              返回（弹 A）             返回（弹 B→挂 A）                          │
                │                                                                              │
                └──────────────────── 面板里点「键盘格」（直接 attach 键盘 → 清栈）───────────────┘
```

补充规则：

- 面板 A 里点「键盘与方案」→ `KeyPanelWindow` 成为面板 B，栈 `[A]`；再点 B 的键盘格 → 直接回键盘并清栈（不是「返回」，是「选择」）。
- 面板 A 里再按一次 A 的入口 token（开关型）→ 视为「返回」，走 `backToPrevious()`。
- 面板 A 的上屏/粘贴/锁定提交（终端动作）→ 直接回键盘清栈。

## 6. 场景矩阵

「栈」一列表示操作后的 `backStack`（`[A,B]` 表示栈底 A、栈顶 B）。

| # | 当前窗口 | 用户操作 | 期望结果 | 操作后栈 |
| --- | --- | --- | --- | --- |
| 1 | 键盘 | 点「键盘与方案」 | 显示 KeyPanel | `[]` |
| 2 | KeyPanel | 点「手写」 | 显示手写板 | `[KeyPanel]` |
| 3 | 手写板 | 点返回 | 回 KeyPanel | `[]` |
| 4 | KeyPanel | 点返回 | 回键盘 | `[]` |
| 5 | 键盘 | 点「符号」 | 显示 Liquid | `[]` |
| 6 | Liquid | 点返回按钮 | 回键盘 | `[]` |
| 7 | Liquid | 点某个符号上屏（未锁定） | 上屏 + 回键盘 | `[]` |
| 8 | Liquid（锁定） | 点符号 | 上屏 + 留在 Liquid | 不变 |
| 9 | 键盘 | 点「剪贴板」 | 显示 Clipboard | `[]` |
| 10 | Clipboard | 点「分词」 | 显示 Segments | `[Clipboard]` |
| 11 | Segments | 点返回 | 回 Clipboard | `[]` |
| 12 | Clipboard | 粘贴（`clipboardReturnAfterPaste=true`） | 回键盘（终端动作） | `[]` |
| 13 | KeyPanel | 点「26 键」/「九宫格」等键盘格 | **立刻显示该键盘**（不是留在面板） | `[]` |
| 14 | KeyPanel | 点「T9」后由于主题缺该 id 映射失败 | 回退到当前键盘，日志 `skip:`，**不切 .default** | `[]` |
| 15 | 手写板 | 再按一次手写入口 token（开关型） | 回上一层（栈空则回键盘） | 按栈 |
| 16 | 面板 A→B | 横竖屏切换（InputView 重建） | 新管理器 `current` 就绪，仍显示键盘；栈丢失但不会异常 | `[]` |
| 17 | 面板 A→B→B' | 连续进入同一面板两次 | 第二次是幂等 no-op（不重建、不压栈） | `[A]` |
| 18 | 任意面板 | 系统返回键 / 输入法被收起再拉起 | 栈清空，落在键盘或原面板（由 `onStartInput` 决定） | `[]` |

## 7. 已知坑（改代码前必读）

1. **`attachWindow(window)` 对同一实例是幂等的**：它直接 return，不重建视图。所以「返回」到已在栈里的同一面板不会再压栈，也不会重置它。
2. **常驻窗（ResidentWindow）的视图是缓存的**：`beforeAttached()` 负责重置内部状态；不要在外层重复 `onCreateView()`。
3. **`BoardWindowManager.current` 每次重建 InputView 会换成新实例**：面板是进程级单例时，必须通过 `BoardWindowManager.current` 拿管理器，不能把管理器存进字段（旧代码注释已说明）。
4. **`HandwritingWindow`/`OcrWindow` 的 `leaveToKeyboard()` 有「already on keyboard」早退**：改成 `backToPrevious()` 后要保留这个早退（否则会多挂一次键盘、把相机/手写状态重置）。
5. **`OcrWindow` 返回前必须 `stopCamera()`**，`HandwritingWindow` 返回前要 `hidePanel()` + `resetHandwritingState()`；这两处清理逻辑不能因为换成 `backToPrevious()` 而丢失。
6. **`LiquidWindow` 的 `locked`**：锁定时不自动回键盘；返回按钮才回。
7. **`KeyPanelWindow` 的键盘格点击**原来是只 `switchKeyboard(id, fromUser=true)`，不挂窗口；现在必须补 `attachWindow(KeyboardWindow)`，否则面板不会消失。
8. **键盘 id 不在主题里时不要硬切 `.default`**：`wanxiangKeyboardIdOrNull()` 返回 null 时应「保持当前键盘」，而不是把用户切到 26 键。

## 8. 日志约定

```
board: attach <window> from <old> stack=[…]
board: back pop <target> (stack=[…])
board: back empty -> keyboard
board: stack cleared by keyboard
```

排查用户反馈时，先看这四类日志即可判断栈是否按预期工作。

## 9. 验收清单

1. 键盘 → 键盘与方案 → 手写 → 返回 → 返回：应依次回到「键盘与方案」「键盘」。
2. 键盘 → 键盘与方案 → 点「26 键 / 九宫格 / 18 键 / 14 键 / 四排七键」：每一次都应立刻看到对应键盘（面板消失）。
3. 部署 Pro / Base / Base-T9 三种形态，重复第 2 条：不得出现「切不到」「在键盘间来回跳」。
4. 键盘 → 剪贴板 → 分词 → 返回 → 返回：应依次回到剪贴板、键盘。
5. 键盘 → 符号 → 点符号（未锁定）→ 应回键盘；锁定后再点符号 → 应留在符号面板。
6. 键盘 → 功能模式 → 再次按功能模式入口 token：应回上一层。
7. 键盘 → 任意面板 → 系统返回键/收起键盘再拉起：不得卡在面板里，也不得出现空白输入区。
8. 横竖屏切换时（任何面板下）：不得崩、不得黑屏、不得把光标区压成 0 高。

## 10. 与主题的关系

主题里 `back` 键原本只是 `send` 一个键码，真正把它变成「回键盘」的是 `KeyboardWindow.onAttached()` 里的
`restoreWanxiangKeyboard()`。加入返回栈后：

- 面板的「←」走 `backToPrevious()`（回上一层）。
- 主题定义的 `back` 仍走原有键码通道，不受影响。

即：**面板 UI 的返回按钮与主题的 back 键是两条独立通道**，不要互相覆盖。
