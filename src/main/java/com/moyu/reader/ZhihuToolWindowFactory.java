package com.moyu.reader;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowFactory;
import com.intellij.ui.content.Content;
import com.intellij.ui.content.ContentFactory;

/** 注册右侧工具窗口。全部是普通 Swing，不需要 JCEF / WebView。 */
public final class ZhihuToolWindowFactory implements ToolWindowFactory {

    @Override
    public void createToolWindowContent(Project project, ToolWindow toolWindow) {
        ZhihuReaderPanel panel = new ZhihuReaderPanel(project, toolWindow);
        // 走服务查找而不是 ContentFactory.getInstance()：后者在不老于 2022.3 的版本才有，
        // 服务查找从 2018.3 起就存在，声明 since-build 231 时不会出现「缺方法」。
        Content content = ApplicationManager.getApplication()
                .getService(ContentFactory.class)
                .createContent(panel, "阅读", false);
        content.setCloseable(false);
        toolWindow.getContentManager().addContent(content);
        Disposer.register(project, panel);
    }
}
