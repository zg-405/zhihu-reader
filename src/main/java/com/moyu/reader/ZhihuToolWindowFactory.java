package com.moyu.reader;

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
        Content content = ContentFactory.getInstance().createContent(panel, "阅读", false);
        content.setCloseable(false);
        toolWindow.getContentManager().addContent(content);
        Disposer.register(project, panel);
    }
}
