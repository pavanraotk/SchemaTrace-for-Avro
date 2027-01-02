package io.github.pavanraotk.schematrace.intellij;

import com.intellij.ui.components.JBList;
import com.intellij.util.ui.JBUI;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.ListCellRenderer;
import javax.swing.ListModel;
import javax.swing.SwingConstants;

/** A list whose lines wrap to its width, so long explanations never need sideways scrolling. */
final class WrappingLineList extends JBList<Line> {

    WrappingLineList(ListModel<Line> model) {
        super(model);
        setCellRenderer(new WrappingRenderer());
        setExpandableItemsEnabled(false);
        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                // Swing caches row heights. Changing the fixed height is the supported way to drop that cache.
                setFixedCellHeight(1);
                setFixedCellHeight(-1);
            }
        });
    }

    @Override
    public boolean getScrollableTracksViewportWidth() {
        return true;
    }

    /** A text area never interprets its content as HTML, which matters because names come from project files. */
    private static final class WrappingRenderer extends JPanel implements ListCellRenderer<Line> {

        private final JLabel icon = new JLabel();
        private final JTextArea text = new JTextArea();

        WrappingRenderer() {
            super(new BorderLayout(JBUI.scale(6), 0));
            setBorder(JBUI.Borders.empty(3, 6));
            icon.setVerticalAlignment(SwingConstants.TOP);
            text.setLineWrap(true);
            text.setWrapStyleWord(true);
            text.setOpaque(false);
            add(icon, BorderLayout.WEST);
            add(text, BorderLayout.CENTER);
        }

        @Override
        public Component getListCellRendererComponent(
                JList<? extends Line> list, Line line, int index, boolean selected, boolean hasFocus) {
            setBackground(selected ? list.getSelectionBackground() : list.getBackground());
            icon.setIcon(line.category().icon);
            icon.setEnabled(list.isEnabled());
            text.setFont(list.getFont());
            text.setEnabled(list.isEnabled());
            text.setForeground(selected ? list.getSelectionForeground() : list.getForeground());
            text.setText(line.text().replaceAll("\\R", " "));
            getAccessibleContext().setAccessibleName(text.getText());
            // The preferred height of a wrapping text area depends on its current width.
            int used = line.category().icon.getIconWidth() + JBUI.scale(6 + 12);
            text.setSize(list.getWidth() > used ? list.getWidth() - used : Short.MAX_VALUE, Short.MAX_VALUE);
            return this;
        }
    }
}
