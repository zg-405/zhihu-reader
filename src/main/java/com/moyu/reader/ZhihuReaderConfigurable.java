package com.moyu.reader;

import com.intellij.openapi.options.Configurable;
import org.jetbrains.annotations.Nullable;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSlider;
import javax.swing.JSpinner;
import javax.swing.SpinnerNumberModel;
import javax.swing.event.ChangeListener;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;

/**
 * 统一设置页：把零散的「Cookie 对话框 / 老板键对话框 / 隐藏的默认值」收敛到 IDEA 标准的
 * Settings → Tools 面板里，集中调字号、长回答折叠阈值、推荐首屏条数、单次渲染回答上限、
 * 默认图片档位。任何改动即时落盘（ZhihuSettings 是 applicationService，自动持久化）。
 */
public final class ZhihuReaderConfigurable implements Configurable {

    private final ZhihuSettings settings = ZhihuSettings.getInstance();

    private JSlider fontSlider;
    private JLabel fontValue;
    private JSpinner collapseSpinner;
    private JSpinner recommendSpinner;
    private JSpinner maxAnswersSpinner;
    private JComboBox<String> imageModeCombo;
    private JCheckBox writeAccountBox;

    @Override
    public String getDisplayName() {
        return "知乎阅读";
    }

    @Nullable
    @Override
    public JComponent createComponent() {
        JPanel root = new JPanel();
        root.setLayout(new BoxLayout(root, BoxLayout.Y_AXIS));
        root.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));

        // 字号缩放
        fontSlider = new JSlider(80, 160, Math.round(settings.getFontScale() * 100f));
        fontSlider.setMajorTickSpacing(20);
        fontSlider.setMinorTickSpacing(10);
        fontSlider.setPaintTicks(true);
        fontSlider.setPaintLabels(true);
        fontValue = new JLabel();
        fontSlider.addChangeListener((ChangeListener) e -> fontValue.setText(fontPct()));
        root.add(labeled("正文字号缩放", "正文与引用文字相对 IDE 主题字号的倍率"));
        root.add(fontValue);
        root.add(fontSlider);

        // 长回答折叠阈值
        collapseSpinner = new JSpinner(new SpinnerNumberModel(
                settings.getCollapseChars() <= 0 ? ZhihuConst.COLLAPSE_CHARS : settings.getCollapseChars(),
                0, 8000, 100));
        root.add(labeled("长回答默认折叠阈值（字符，0 = 永不折叠）",
                "正文超过此长度时先显示前 N 字，底部可「展开全文」"));
        root.add(collapseSpinner);

        // 推荐首屏条数
        recommendSpinner = new JSpinner(new SpinnerNumberModel(
                settings.getRecommendItems(), 6, 60, 1));
        root.add(labeled("推荐首屏条数", "推荐一页只有 6~7 条，这里决定第一屏凑够多少条（越大越慢）"));
        root.add(recommendSpinner);

        // 单次渲染回答上限
        maxAnswersSpinner = new JSpinner(new SpinnerNumberModel(
                settings.getMaxRenderedAnswers(), 20, 500, 10));
        root.add(labeled("单次渲染回答上限", "问题下回答极多时，最多展开多少条，避免 UI 卡死"));
        root.add(maxAnswersSpinner);

        // 默认图片档位
        imageModeCombo = new JComboBox<String>(new String[]{
                "纯文字（不发图片请求）", "缩略图（小图）", "原图"});
        int idx = "full".equals(settings.getImageMode()) ? 2
                : "thumb".equals(settings.getImageMode()) ? 1 : 0;
        imageModeCombo.setSelectedIndex(idx);
        root.add(labeled("默认图片档位", "新会话首次打开时使用的图片显示档位"));
        root.add(imageModeCombo);

        // 回写账号最近浏览（实验）
        writeAccountBox = new JCheckBox("把插件里读过的文章/回答/视频同步到知乎账号「最近浏览」（实验）",
                settings.isWriteAccountHistory());
        writeAccountBox.setToolTipText("开启后在插件内每次点开内容会异步回写账号浏览记录（POST /api/v4/read_history/add）。"
                + "与阅读链路完全隔离、失败静默；这是写操作，若担心风控可保持关闭。");
        root.add(Box.createVerticalStrut(8));
        root.add(writeAccountBox);

        fontValue.setText(fontPct());
        root.add(Box.createVerticalGlue());
        return root;
    }

    private String fontPct() {
        return String.format("当前 %.0f%%", fontSlider.getValue() / 100.0);
    }

    private JPanel labeled(String title, String hint) {
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.setMaximumSize(new Dimension(Integer.MAX_VALUE, Integer.MAX_VALUE));
        JLabel t = new JLabel(title);
        t.setFont(t.getFont().deriveFont(Font.BOLD, 12f));
        JLabel h = new JLabel(hint);
        h.setFont(h.getFont().deriveFont(Font.PLAIN, 11f));
        java.awt.Color hintFg = javax.swing.UIManager.getColor("Label.disabledForeground");
        h.setForeground(hintFg != null ? hintFg : java.awt.Color.GRAY);
        p.add(t);
        p.add(h);
        p.add(Box.createVerticalStrut(2));
        return p;
    }

    @Override
    public boolean isModified() {
        if (Math.abs((fontSlider.getValue() / 100.0f) - settings.getFontScale()) > 0.001f) return true;
        int col = (Integer) collapseSpinner.getValue();
        if ((col <= 0 ? ZhihuConst.COLLAPSE_CHARS : col) != (settings.getCollapseChars() <= 0
                ? ZhihuConst.COLLAPSE_CHARS : settings.getCollapseChars())) return true;
        if ((Integer) recommendSpinner.getValue() != settings.getRecommendItems()) return true;
        if ((Integer) maxAnswersSpinner.getValue() != settings.getMaxRenderedAnswers()) return true;
        int sel = imageModeCombo.getSelectedIndex();
        String want = sel == 2 ? ZhihuSettings.IMAGE_FULL
                : sel == 1 ? ZhihuSettings.IMAGE_THUMB : ZhihuSettings.IMAGE_TEXT;
        if (!want.equals(settings.getImageMode())) return true;
        if (writeAccountBox.isSelected() != settings.isWriteAccountHistory()) return true;
        return false;
    }

    @Override
    public void apply() {
        settings.setFontScale(fontSlider.getValue() / 100.0f);
        int col = (Integer) collapseSpinner.getValue();
        settings.setCollapseChars(col);
        settings.setRecommendItems((Integer) recommendSpinner.getValue());
        settings.setMaxRenderedAnswers((Integer) maxAnswersSpinner.getValue());
        int sel = imageModeCombo.getSelectedIndex();
        settings.setImageMode(sel == 2 ? ZhihuSettings.IMAGE_FULL
                : sel == 1 ? ZhihuSettings.IMAGE_THUMB : ZhihuSettings.IMAGE_TEXT);
        settings.setWriteAccountHistory(writeAccountBox.isSelected());
        // 即时让正在显示的面板反映新设置（字号 / 折叠 / 上限 / 档位）
        ZhihuReaderPanel.rerenderActive();
    }

    @Override
    public void reset() {
        fontSlider.setValue(Math.round(settings.getFontScale() * 100f));
        collapseSpinner.setValue(settings.getCollapseChars() <= 0
                ? ZhihuConst.COLLAPSE_CHARS : settings.getCollapseChars());
        recommendSpinner.setValue(settings.getRecommendItems());
        maxAnswersSpinner.setValue(settings.getMaxRenderedAnswers());
        int idx = "full".equals(settings.getImageMode()) ? 2
                : "thumb".equals(settings.getImageMode()) ? 1 : 0;
        imageModeCombo.setSelectedIndex(idx);
        writeAccountBox.setSelected(settings.isWriteAccountHistory());
    }
}
