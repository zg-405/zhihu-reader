package com.moyu.reader;

import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;

/**
 * 老板键式快捷键：一键在「纯文字 / 缩略图 / 原图」三档间循环（配图与答主头像一起开关）。
 *
 * <p>复用 {@link BossKeyUtil} 的自定义按键机制，只是 action id 不同。{@link #update} 做幂等懒注册，
 * 保证工具窗口还没打开过时该快捷键也已经生效；注册失败不置位，下次再试。</p>
 */
public final class ImageToggleAction extends AnAction {

    private static volatile boolean applied;
    private static volatile boolean applying;

    @Override
    public void actionPerformed(AnActionEvent e) {
        ZhihuReaderPanel panel = ZhihuReaderPanel.currentPanel();
        if (panel != null && !panel.disposed) {
            panel.toggleImages();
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
        if (!applied && !applying) {
            applying = true;
            try {
                applied = BossKeyUtil.applyTo(
                        ZhihuConst.IMAGE_TOGGLE_ACTION_ID,
                        ZhihuSettings.getInstance().getImageToggleKey());
            } finally {
                applying = false;
            }
        }
    }
}
