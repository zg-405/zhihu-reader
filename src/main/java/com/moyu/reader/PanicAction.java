package com.moyu.reader;

import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowManager;

/** 老板键：一键收起 / 呼出阅读窗口。 */
public final class PanicAction extends AnAction {

    /**
     * 老板键是「可自定义」的，plugin.xml 里没有写死快捷键，改由运行时注册到 Keymap。
     * update() 是 AnAction 里跨版本最稳定的钩子：菜单展开 / 快捷键刷新时都会调，
     * 用它做一次幂等懒注册，保证工具窗口还没打开过时老板键也已经生效。
     * 注册失败不置位，下次 update() 会重试（例如 IDE 刚启动、Keymap 服务尚未就绪）。
     */
    private static volatile boolean bossKeyRegistered;
    private static volatile boolean bossKeyApplying;

    @Override
    public void actionPerformed(AnActionEvent e) {
        Project project = e.getProject();
        if (project == null) {
            return;
        }
        ToolWindow window = ToolWindowManager.getInstance(project)
                .getToolWindow(ZhihuConst.TOOL_WINDOW_ID);
        if (window == null) {
            return;
        }
        if (window.isVisible()) {
            window.hide(null);
        } else {
            window.activate(null, false, false);
        }
    }

    /** 2022.3 起 AnAction.update() 必须声明执行线程，否则 Plugin Verifier 判为兼容性问题。 */
    @Override
    public ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.EDT;
    }

    @Override
    public void update(AnActionEvent e) {
        e.getPresentation().setEnabledAndVisible(e.getProject() != null);
        if (!bossKeyRegistered && !bossKeyApplying) {
            // 改 keymap 可能同步触发另一次 update()，先占位防重入；失败则下次再试
            bossKeyApplying = true;
            try {
                bossKeyRegistered = BossKeyUtil.apply(ZhihuSettings.getInstance().getBossKey());
            } finally {
                bossKeyApplying = false;
            }
        }
    }
}
