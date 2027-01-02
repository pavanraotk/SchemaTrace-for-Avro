package io.github.pavanraotk.schematrace.intellij;

import com.intellij.ui.ColoredTreeCellRenderer;
import com.intellij.ui.SimpleTextAttributes;
import com.intellij.ui.treeStructure.Tree;
import io.github.pavanraotk.schematrace.core.Difference.Step;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;
import java.util.stream.Collectors;
import javax.swing.JTree;
import javax.swing.event.TreeExpansionEvent;
import javax.swing.event.TreeExpansionListener;
import javax.swing.event.TreeWillExpandListener;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.ExpandVetoException;
import javax.swing.tree.TreePath;
import org.jetbrains.annotations.NotNull;

/**
 * The changes, grouped by version and then by the structure of the schema. It only holds places where something changed, so a
 * recursive type cannot make it endless.
 */
final class ChangeTree extends Tree {

    /**
     * @param key identifies the group across results
     * @param line the change this node shows, or null for a group
     * @param summary counts everything in the group, whatever a search hides
     */
    record Entry(String key, String label, Line line, String summary, Line.Category worst) {

        @Override
        public String toString() { // Read by screen readers.
            return line == null ? label + " (" + summary + ")" : label.isEmpty() ? line.shortText() : label + ": " + line.shortText();
        }
    }

    /** One level while the tree is being built. */
    private static final class Level {
        final List<Line> lines = new ArrayList<>();
        final Map<Step, Level> inner = new LinkedHashMap<>();

        void collect(List<Line> all) {
            all.addAll(lines);
            inner.values().forEach(level -> level.collect(all));
        }
    }

    /** What the user has opened or closed. Everything else follows the default. */
    private final Map<String, Boolean> chosen = new HashMap<>();
    private boolean searching;
    private boolean versionsOpen;
    private boolean applying;

    ChangeTree() {
        super(new DefaultTreeModel(new DefaultMutableTreeNode()));
        setRootVisible(false);
        setShowsRootHandles(true);
        setCellRenderer(new Renderer());
        addTreeExpansionListener(new TreeExpansionListener() {
            @Override
            public void treeExpanded(TreeExpansionEvent event) {
                remember(event, true);
            }

            @Override
            public void treeCollapsed(TreeExpansionEvent event) {
                remember(event, false);
            }
        });
        addTreeWillExpandListener(new TreeWillExpandListener() {
            @Override
            public void treeWillExpand(TreeExpansionEvent event) {}

            @Override
            public void treeWillCollapse(TreeExpansionEvent event) throws ExpandVetoException {
                if (searching && !applying) {
                    throw new ExpandVetoException(event, "Groups stay open during a search so they cannot hide results");
                }
            }
        });
    }

    private void remember(TreeExpansionEvent event, boolean open) {
        if (!applying && !searching && entry(event.getPath()) != null) {
            chosen.put(entry(event.getPath()).key(), open);
            if (open) {
                applyExpansion();
            }
        }
    }

    /** @param query empty to show everything */
    void show(List<Line> changes, IntFunction<String> versionLabel, String query) {
        searching = !query.isEmpty();
        Map<Integer, Level> versions = new LinkedHashMap<>();
        for (Line line : changes) {
            Level level = versions.computeIfAbsent(line.version(), each -> new Level());
            for (Step step : line.place()) {
                level = level.inner.computeIfAbsent(step, each -> new Level());
            }
            level.lines.add(line);
        }
        // With several versions, their summaries give the overview. One version is shown open.
        versionsOpen = versions.size() == 1;
        DefaultMutableTreeNode root = new DefaultMutableTreeNode();
        versions.forEach((version, level) -> add(root, version + " " + versionLabel.apply(version), versionLabel.apply(version), level, query));
        applying = true;
        try {
            setModel(new DefaultTreeModel(root));
        } finally {
            applying = false;
        }
        applyExpansion();
    }

    private static void add(DefaultMutableTreeNode parent, String key, String label, Level level, String query) {
        List<Line> all = new ArrayList<>();
        level.collect(all);
        List<Line> shown = all.stream().filter(line -> line.matches(query)).toList();
        if (shown.isEmpty()) {
            return;
        }
        if (all.size() == 1 && level.inner.isEmpty()) {
            parent.add(new DefaultMutableTreeNode(new Entry(key, label, all.getFirst(), "", all.getFirst().category())));
            return;
        }
        Map<Line.Category, Long> counts = all.stream().collect(Collectors.groupingBy(Line::category, java.util.TreeMap::new, Collectors.counting()));
        String summary = counts.entrySet().stream().map(each -> each.getValue() + " " + each.getKey().label
                + (each.getKey() == Line.Category.RISK && each.getValue() > 1 ? "s" : "")).collect(Collectors.joining(" · "));
        DefaultMutableTreeNode node = new DefaultMutableTreeNode(new Entry(key, label, null, summary, counts.keySet().iterator().next()));
        parent.add(node);
        for (Line line : level.lines) {
            if (line.matches(query)) {
                node.add(new DefaultMutableTreeNode(new Entry(key, "", line, "", line.category())));
            }
        }
        level.inner.forEach((step, inner) -> add(node, key + "\n" + step.level() + step.name(), label(step), inner, query));
    }

    private static String label(Step step) {
        return switch (step.level()) {
            case ROOT, FIELD -> step.name() + (step.previousName() == null ? "" : " (was " + step.previousName() + ")");
            case ITEMS -> "each item";
            case VALUES -> "each value";
            case BRANCH -> "if it is a " + step.name();
        };
    }

    void expandAll() {
        chooseAll(true);
    }

    void collapseAll() {
        chooseAll(false);
    }

    private void chooseAll(boolean open) {
        groups().forEach(node -> chosen.put(((Entry) node.getUserObject()).key(), open));
        applyExpansion();
    }

    private List<DefaultMutableTreeNode> groups() {
        List<DefaultMutableTreeNode> groups = new ArrayList<>();
        Enumeration<?> nodes = ((DefaultMutableTreeNode) getModel().getRoot()).preorderEnumeration();
        while (nodes.hasMoreElements()) {
            DefaultMutableTreeNode node = (DefaultMutableTreeNode) nodes.nextElement();
            if (node.getUserObject() != null && !node.isLeaf()) {
                groups.add(node);
            }
        }
        return groups;
    }

    private void applyExpansion() {
        applying = true;
        try {
            List<DefaultMutableTreeNode> groups = groups();
            // Opening a group also opens those around it, so the closed ones are closed last, innermost first.
            groups.stream().filter(this::open).forEach(node -> expandPath(new TreePath(node.getPath())));
            groups.reversed().stream().filter(node -> !open(node)).forEach(node -> collapsePath(new TreePath(node.getPath())));
        } finally {
            applying = false;
        }
    }

    private boolean open(DefaultMutableTreeNode node) {
        return searching || chosen.getOrDefault(((Entry) node.getUserObject()).key(), versionsOpen || node.getLevel() > 1);
    }

    private static Entry entry(TreePath path) {
        return (Entry) ((DefaultMutableTreeNode) path.getLastPathComponent()).getUserObject();
    }

    /** The change at a path, or null for a group. */
    static Line lineAt(TreePath path) {
        return path == null || entry(path) == null ? null : entry(path).line();
    }

    /** Draws plain text: names come from project files and must never be read as HTML. */
    private static final class Renderer extends ColoredTreeCellRenderer {
        @Override
        public void customizeCellRenderer(
                @NotNull JTree tree, Object value, boolean selected, boolean expanded, boolean leaf, int row, boolean hasFocus) {
            if (!(value instanceof DefaultMutableTreeNode node) || !(node.getUserObject() instanceof Entry entry)) {
                return;
            }
            // A tick on a group could be taken to mean that the whole group is safe.
            if (entry.line() != null || entry.worst() != Line.Category.COMPATIBLE) {
                setIcon(entry.worst().icon);
            }
            if (!entry.label().isEmpty()) {
                append(entry.label(), SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES);
                append("  ");
            }
            if (entry.line() != null) {
                append(entry.line().shortText().replaceAll("\\R", " "));
            } else if (!expanded) {
                append(entry.summary(), SimpleTextAttributes.GRAYED_ATTRIBUTES);
            }
        }
    }
}
