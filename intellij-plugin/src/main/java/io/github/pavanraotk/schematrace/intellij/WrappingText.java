package io.github.pavanraotk.schematrace.intellij;

import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import javax.swing.JTextArea;

/** A label that wraps, so a statement about what was checked is never cut off. It never reads its text as HTML. */
final class WrappingText extends JTextArea {

    WrappingText() {
        setLineWrap(true);
        setWrapStyleWord(true);
        setEditable(false);
        setFocusable(false);
        setOpaque(false);
        setBorder(JBUI.Borders.empty(2, 8));
        setAlignmentX(LEFT_ALIGNMENT);
        addComponentListener(new ComponentAdapter() {
            private int width;

            @Override
            public void componentResized(ComponentEvent e) {
                if (width != getWidth()) { // The height needed depends on the width, which is only known now.
                    width = getWidth();
                    revalidate();
                }
            }
        });
    }

    @Override
    public void updateUI() {
        super.updateUI();
        setFont(UIUtil.getLabelFont());
        setForeground(UIUtil.getLabelForeground());
    }
}
