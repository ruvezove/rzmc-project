package org.purpurmc.purpur.gui;

import javax.swing.UIManager;
import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.TextComponent;

import javax.swing.JTextPane;
import javax.swing.Timer;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyleContext;
import java.util.Set;

public class JColorTextPane extends JTextPane {
    private static final GUIColor DEFAULT_COLOR;
    static {
        DEFAULT_COLOR = UIManager.getSystemLookAndFeelClassName().equals("com.sun.java.swing.plaf.gtk.GTKLookAndFeel")
            ? GUIColor.WHITE : GUIColor.BLACK;
    }


    // Only the fixed GUI palette is cached. Do not retain arbitrary RGB values.
    private final AttributeSet[] styles = new AttributeSet[GUIColor.values().length * 16];

    public void append(String msg) {
        if (msg != null && msg.indexOf('\u00a7') < 0) {
            if (msg.isEmpty()) {
                return;
            }
            int plain = DEFAULT_COLOR.ordinal() * 16;
            AttributeSet attr = this.styles[plain];
            if (attr != null) {
                try {
                    getDocument().insertString(getDocument().getLength(), msg, attr);
                } catch (BadLocationException ignore) {
                }
                return;
            }
        }
        // TODO: update to use adventure instead
        BaseComponent[] components = TextComponent.fromLegacyText(DEFAULT_COLOR.getCode() + msg, DEFAULT_COLOR.getChatColor());
        for (BaseComponent component : components) {
            String text = component.toPlainText();
            if (text == null || text.isEmpty()) {
                continue;
            }

            GUIColor guiColor = GUIColor.getColor(component.getColor());
            int flags = (component.isBold() ? 1 : 0) | (component.isItalic() ? 2 : 0)
                | (component.isUnderlined() ? 4 : 0) | (component.isStrikethrough() ? 8 : 0);
            int key = guiColor == null ? -1 : guiColor.ordinal() * 16 + flags;
            AttributeSet attr = key < 0 ? null : this.styles[key];
            if (attr == null) {
                java.awt.Color foreground = guiColor == null ? component.getColor().getColor() : guiColor.getColor();
                StyleContext context = StyleContext.getDefaultStyleContext();
                attr = context.addAttribute(SimpleAttributeSet.EMPTY, StyleConstants.Foreground, foreground);
                attr = context.addAttribute(attr, StyleConstants.CharacterConstants.Bold, component.isBold());
                attr = context.addAttribute(attr, StyleConstants.CharacterConstants.Italic, component.isItalic());
                attr = context.addAttribute(attr, StyleConstants.CharacterConstants.Underline, component.isUnderlined());
                attr = context.addAttribute(attr, StyleConstants.CharacterConstants.StrikeThrough, component.isStrikethrough());
                if (key >= 0) {
                    this.styles[key] = attr;
                }
            }
            try {
                int pos = getDocument().getLength();
                getDocument().insertString(pos, text, attr);

                if (component.isObfuscated()) {
                    // dirty hack to blink some text
                    Blink blink = new Blink(pos, text.length(), attr, StyleContext.getDefaultStyleContext().addAttribute(attr, StyleConstants.Foreground, getBackground()));
                    if (this.blinks == null) {
                        this.blinks = new java.util.ArrayList<>();
                        BLINKING_PANES.add(this);
                        BLINK_TIMER.start();
                    }
                    this.blinks.add(blink);
                }
            } catch (BadLocationException ignore) {
            }
        }
    }

    // Spans belong to their pane. The shared EDT timer must not keep discarded panes alive.
    private java.util.List<Blink> blinks;
    private static final Set<JColorTextPane> BLINKING_PANES = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    private static boolean SYNC_BLINK;
    private static final Timer BLINK_TIMER = new Timer(500, e -> {
        if (BLINKING_PANES.isEmpty()) {
            ((Timer)e.getSource()).stop();
            return;
        }
        SYNC_BLINK = !SYNC_BLINK;
        BLINKING_PANES.forEach(pane -> pane.blinks.forEach(Blink::blink));
    });

    public class Blink {
        private final int start, length;
        private final AttributeSet attr1, attr2;

        private Blink(int start, int length, AttributeSet attr1, AttributeSet attr2) {
            this.start = start;
            this.length = length;
            this.attr1 = attr1;
            this.attr2 = attr2;
        }

        private void blink() {
            getStyledDocument().setCharacterAttributes(start, length, SYNC_BLINK ? attr1 : attr2, true);
        }
    }
}
