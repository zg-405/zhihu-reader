package com.moyu.reader;

import com.intellij.openapi.actionSystem.KeyboardShortcut;
import com.intellij.openapi.actionSystem.Shortcut;
import com.intellij.openapi.keymap.Keymap;
import com.intellij.openapi.keymap.KeymapManager;

import javax.swing.KeyStroke;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;

/**
 * 把老板键动态绑定到全局快捷键。
 *
 * <p>plugin.xml 里不再写死 {@code <keyboard-shortcut>}，改由这里在运行时按用户设置的
 * 按键描述注册到当前激活的 Keymap 上，所以「老板键可以自定义」。</p>
 *
 * <p>按键描述刻意用数值形式 {@code "modifiers:keyCode"}（如 {@code "640:90"} = Ctrl+Alt+Z），
 * 而不是 {@code "ctrl alt Z"} 这种文字：实测 {@code KeyStroke.getKeyStroke(String)} 对
 * 「Page Up / F5 / 空格」等按键名解析会返回 null，只有数值形式能无损往返。</p>
 */
public final class BossKeyUtil {

    /** 默认 Ctrl+Alt+Z。修饰键用 extended mask（新式），与按键事件的 getModifiersEx() 对齐。 */
    public static final String DEFAULT_SPEC =
            (InputEvent.CTRL_DOWN_MASK | InputEvent.ALT_DOWN_MASK) + ":" + KeyEvent.VK_Z;

    /** 默认 Ctrl+Alt+M（M = 媒体/图片）。与老板键默认组合区分开，避免撞键。 */
    public static final String IMG_TOGGLE_DEFAULT_SPEC =
            (InputEvent.CTRL_DOWN_MASK | InputEvent.ALT_DOWN_MASK) + ":" + KeyEvent.VK_M;

    /** 允许作为老板键的修饰键位；至少一个修饰键才算有效组合，避免单键劫持打字。 */
    public static final int MODIFIER_MASK =
            InputEvent.CTRL_DOWN_MASK | InputEvent.ALT_DOWN_MASK
                    | InputEvent.SHIFT_DOWN_MASK | InputEvent.META_DOWN_MASK;

    private BossKeyUtil() {
    }

    /**
     * 重新绑定：先清掉该 action 上所有键盘快捷键，再挂用户设置的那个。
     *
     * @return 是否注册成功；失败时调用方可在稍后重试
     */
    public static boolean apply(String spec) {
        return applyTo(ZhihuConst.BOSS_ACTION_ID, spec);
    }

    /**
     * 通用绑定：把任意 action id 上的键盘快捷键替换成用户设置的那个。
     * 老板键与「切换图片」共用同一套按键编码与注册逻辑，只是 action id 不同。
     *
     * @return 是否注册成功；失败时调用方可在稍后重试
     */
    public static boolean applyTo(String actionId, String spec) {
        try {
            KeymapManager km = KeymapManager.getInstance();
            if (km == null) {
                return false;
            }
            Keymap keymap = km.getActiveKeymap();
            if (keymap == null) {
                return false;
            }
            for (Shortcut sc : keymap.getShortcuts(actionId)) {
                if (sc instanceof KeyboardShortcut) {
                    keymap.removeShortcut(actionId, sc);
                }
            }
            KeyStroke ks = toKeyStroke(spec);
            if (ks == null) {
                return false;
            }
            keymap.addShortcut(actionId, new KeyboardShortcut(ks, null));
            // addShortcut / removeShortcut 直接改 active keymap 实例，按键分发每次实时查该实例，
            // 无需再 fire —— KeymapManager.fireKeymapChanged() 在新版平台已被移除。
            return true;
        } catch (Throwable ignored) {
            // 非关键路径：快捷键没绑上顶多不能用键盘隐藏窗口，折叠条上的「隐藏窗口」按钮仍能收
            return false;
        }
    }

    /** "modifiers:keyCode" -> KeyStroke；解析失败返回 null。 */
    public static KeyStroke toKeyStroke(String spec) {
        int[] pair = parse(spec);
        if (pair == null) {
            return null;
        }
        // 注意参数顺序：(keyCode, modifiers)
        return KeyStroke.getKeyStroke(pair[1], pair[0]);
    }

    /** 把按键事件编码成可持久化的 "modifiers:keyCode"。 */
    public static String encode(int modifiersEx, int keyCode) {
        return (modifiersEx & MODIFIER_MASK) + ":" + keyCode;
    }

    /** 展示用，如 "Ctrl+Alt+Z"。 */
    public static String display(String spec) {
        int[] pair = parse(spec);
        if (pair == null) {
            return display(DEFAULT_SPEC);
        }
        String mods = InputEvent.getModifiersExText(pair[0]);
        String key = KeyEvent.getKeyText(pair[1]);
        return mods.length() == 0 ? key : mods + "+" + key;
    }

    private static int[] parse(String spec) {
        if (spec == null) {
            return null;
        }
        int colon = spec.indexOf(':');
        if (colon < 0) {
            return null;
        }
        try {
            int mods = Integer.parseInt(spec.substring(0, colon).trim());
            int code = Integer.parseInt(spec.substring(colon + 1).trim());
            if (code <= 0) {
                return null;
            }
            return new int[]{mods, code};
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
