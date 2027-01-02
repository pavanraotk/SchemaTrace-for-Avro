package io.github.pavanraotk.schematrace.intellij;

import com.intellij.icons.AllIcons;
import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionToolbar;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.application.ApplicationActivationListener;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.editor.event.DocumentEvent;
import com.intellij.openapi.editor.event.DocumentListener;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.FileEditorManagerEvent;
import com.intellij.openapi.fileEditor.FileEditorManagerListener;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.DumbAwareToggleAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.SimpleToolWindowPanel;
import com.intellij.openapi.util.Computable;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.openapi.vfs.newvfs.BulkFileListener;
import com.intellij.openapi.vfs.newvfs.events.VFileEvent;
import com.intellij.openapi.wm.IdeFrame;
import com.intellij.testFramework.LightVirtualFile;
import com.intellij.ui.ColoredListCellRenderer;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.JBSplitter;
import com.intellij.ui.SearchTextField;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTabbedPane;
import com.intellij.ui.table.JBTable;
import com.intellij.util.Alarm;
import com.intellij.util.EnvironmentUtil;
import com.intellij.util.concurrency.AppExecutorUtil;
import com.intellij.util.ui.JBFont;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import io.github.pavanraotk.schematrace.core.CompatibilityPolicy;
import io.github.pavanraotk.schematrace.core.Direction;
import io.github.pavanraotk.schematrace.core.HistoryResult;
import io.github.pavanraotk.schematrace.core.PolicyFile;
import io.github.pavanraotk.schematrace.core.PolicyResult;
import io.github.pavanraotk.schematrace.git.GitBaselineReader;
import io.github.pavanraotk.schematrace.git.GitExecutable;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.FlowLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import javax.swing.DefaultComboBoxModel;
import javax.swing.DefaultListModel;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.ListSelectionModel;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.TestOnly;

/** The tool window: policy, versions, verdict, matrix and explanations for the schema being edited. */
final class SchemaTracePanel extends SimpleToolWindowPanel implements Disposable {

    private static final Logger LOG = Logger.getInstance(SchemaTracePanel.class);
    private static final Duration GIT_TIMEOUT = Duration.ofSeconds(10);
    private static final int TYPING_PAUSE_MS = 300;
    /** More than this would not fit on a line. The table names every version in any case. */
    private static final int MAX_NAMED_VERSIONS = 6;
    /** Each wrapped line is measured on the UI thread, and hundreds of versions can have many thousands of them. */
    private static final int MAX_LINES = 500;
    private static final String SCOPE_NOTICE = "Covers Avro compatibility with the listed Git versions only, not Schema Registry "
            + "history, the versions your consumers run or application code. Semantic risks are SchemaTrace's own checks.";

    private final Project project;
    private final VirtualFile projectFolder;
    private final BaselineSettings settings;

    private final ComboBox<CompatibilityPolicy> policyBox = new ComboBox<>();
    private final JButton saveButton = new JButton("Save for Team");
    private final JBLabel policyNote = plainLabel();
    private final JBLabel comparedWith = new JBLabel("Compare with:");
    private final ComboBox<String> baselineBox = new ComboBox<>();
    private final JButton versionsButton = new JButton("Change…");
    private final JBLabel candidateLabel = plainLabel();
    private final JBLabel verdictLabel = plainLabel();
    private final JBLabel directionsLabel = plainLabel();
    private final WrappingText scopeLabel = new WrappingText();
    private final JBLabel fallbackLabel = new JBLabel(AllIcons.General.Warning);
    private final WrappingText fallbackText = new WrappingText();
    private final JPanel fallback = new JPanel(new BorderLayout());
    private JPanel policyRow;
    private JPanel versionsRow;
    private final VersionTableModel tableModel = new VersionTableModel();
    private final JBTable table = new JBTable(tableModel);
    private final DefaultListModel<Line> lineModel = new DefaultListModel<>();
    private final WrappingLineList lines = new WrappingLineList(lineModel);
    private final DefaultListModel<Line> changeModel = new DefaultListModel<>();
    private final WrappingLineList changes = new WrappingLineList(changeModel);
    private final ChangeTree changeTree = new ChangeTree();
    private final JPanel changeViews = new JPanel(new CardLayout());
    private final SearchTextField search = new SearchTextField(false);
    private final JBTabbedPane tabs = new JBTabbedPane();

    private final Alarm typing = new Alarm(Alarm.ThreadToUse.SWING_THREAD, this);
    /** Each run takes a new number. A run whose number is no longer current stops, and its result is dropped. */
    private final AtomicInteger generation = new AtomicInteger();
    /** Chosen here but not saved for the team. Forgotten when the project closes. */
    private Optional<CompatibilityPolicy> chosen = Optional.empty();
    private VirtualFile candidate;
    private Check.Outcome outcome;
    private boolean current;
    private boolean updatingControls;
    private Object shownDefault;
    private volatile boolean disposed;

    SchemaTracePanel(Project project, @Nullable VirtualFile projectFolder) {
        super(true, true);
        this.project = project;
        this.projectFolder = projectFolder != null && projectFolder.isInLocalFileSystem() ? projectFolder : null;
        this.settings = new BaselineSettings(project);

        buildControls();
        setContent(buildContent());
        listen();

        for (VirtualFile file : FileEditorManager.getInstance(project).getSelectedFiles()) {
            if (isSchema(file)) {
                candidate = file;
            }
        }
        refresh();
    }

    private void buildControls() {
        policyBox.setModel(new DefaultComboBoxModel<>(CompatibilityPolicy.values()));
        policyBox.setSelectedItem(null);
        policyBox.setRenderer(new ColoredListCellRenderer<>() {
            @Override
            protected void customizeCellRenderer(@NotNull JList<? extends CompatibilityPolicy> list,
                    CompatibilityPolicy policy, int index, boolean selected, boolean hasFocus) {
                append(policy == null ? "Choose your team's policy" : policy.name());
            }
        });
        policyBox.addActionListener(e -> {
            if (!updatingControls && policyBox.getSelectedItem() instanceof CompatibilityPolicy policy) {
                choosePolicy(policy);
            }
        });
        saveButton.setToolTipText("Write this policy to " + PolicyFile.NAME + " in the project folder, to commit and share");
        saveButton.addActionListener(e -> savePolicy());
        saveButton.setEnabled(false);
        versionsButton.setVisible(false);

        baselineBox.setEditable(true);
        // Reference names come from the repository. This renderer never interprets them as HTML.
        baselineBox.setRenderer(new ColoredListCellRenderer<>() {
            @Override
            protected void customizeCellRenderer(
                    @NotNull JList<? extends String> list, String value, int index, boolean selected, boolean hasFocus) {
                append(value == null ? "" : value);
            }
        });
        baselineBox.setToolTipText("A local branch, tag or commit. Press Enter after typing one");
        baselineBox.setSelectedItem(settings.single());
        shownDefault = baselineBox.getEditor().getItem();
        baselineBox.addActionListener(e -> {
            if (!updatingControls && baselineBox.getSelectedItem() instanceof String reference && !reference.isBlank()) {
                chooseBaseline(reference.trim());
            }
        });
        versionsButton.addActionListener(e -> {
            boolean found = settings.several().isEmpty();
            List<String> selected = !found ? settings.several() : outcome == null ? List.of() : outcome.sources().stream()
                    .filter(source -> source.commit() != null).map(Check.Source::reference).toList();
            VersionsDialog dialog = new VersionsDialog(
                    project, outcome == null ? List.of() : outcome.references(), selected, found);
            if (dialog.showAndGet()) {
                chooseVersions(dialog.selected());
            }
        });

        verdictLabel.setFont(JBFont.h3().asBold());
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setShowGrid(false);
        for (int column = 0; column < table.getColumnCount(); column++) {
            table.getColumnModel().getColumn(column).setPreferredWidth(JBUI.scale(VersionTableModel.width(column)));
        }
        table.getEmptyText().setText("No versions checked");
        table.getSelectionModel().addListSelectionListener(e -> showLines());
        for (WrappingLineList list : List.of(lines, changes)) {
            list.getEmptyText().setText("");
            list.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (e.getClickCount() == 2 && list.getSelectedValue() != null) {
                        navigate(list.getSelectedValue());
                    }
                }
            });
        }
        changeTree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                Line line = ChangeTree.lineAt(changeTree.getPathForLocation(e.getX(), e.getY()));
                if (e.getClickCount() == 2 && line != null) {
                    navigate(line);
                }
            }
        });
        search.getTextEditor().getEmptyText().setText("Search field paths");
        search.addDocumentListener(new DocumentAdapter() {
            @Override
            protected void textChanged(@NotNull javax.swing.event.DocumentEvent e) {
                showLines();
            }
        });
    }

    private JComponent buildContent() {
        JButton refreshButton = new JButton("Check Again", AllIcons.Actions.Refresh);
        refreshButton.addActionListener(e -> refresh());
        JPanel header = new JPanel();
        header.setLayout(new javax.swing.BoxLayout(header, javax.swing.BoxLayout.Y_AXIS));
        header.setBorder(JBUI.Borders.empty(4, 4, 8, 4));
        policyRow = row(new JBLabel("Required policy:"), policyBox, saveButton, policyNote);
        versionsRow = row(comparedWith, baselineBox, versionsButton, refreshButton, candidateLabel);
        header.add(policyRow);
        header.add(versionsRow);
        header.add(row(verdictLabel));
        header.add(row(directionsLabel));
        fallbackLabel.setBorder(JBUI.Borders.emptyLeft(8));
        fallbackText.setText("This repository has no main or master branch, so what you have checked out (HEAD) was used instead. "
                + "Commits on your own branch then count as earlier versions. Choose the versions yourself to avoid that.");
        fallback.add(fallbackLabel, BorderLayout.WEST);
        fallback.add(fallbackText, BorderLayout.CENTER);
        fallback.setAlignmentX(LEFT_ALIGNMENT);
        fallback.setVisible(false);
        header.add(fallback);
        header.add(scopeLabel);

        JBSplitter splitter = new JBSplitter(false, 0.5f);
        splitter.setFirstComponent(new JBScrollPane(table));
        changeViews.add(new JBScrollPane(changes), Boolean.FALSE.toString());
        changeViews.add(new JBScrollPane(changeTree), Boolean.TRUE.toString());
        tabs.addTab("Problems", new JBScrollPane(lines));
        tabs.addTab("All Changes", changeViews);
        tabs.setToolTipTextAt(1, "A type used in several places is listed once, where it first appears");
        JPanel details = new JPanel(new BorderLayout());
        JPanel controls = new JPanel(new BorderLayout());
        controls.add(search, BorderLayout.CENTER);
        controls.add(changesToolbar(), BorderLayout.EAST);
        details.add(controls, BorderLayout.NORTH);
        details.add(tabs, BorderLayout.CENTER);
        splitter.setSecondComponent(details);
        WrappingText notice = new WrappingText();
        notice.setText(SCOPE_NOTICE);
        notice.setForeground(UIUtil.getContextHelpForeground());
        JPanel content = new JPanel(new BorderLayout());
        content.add(header, BorderLayout.NORTH);
        content.add(notice, BorderLayout.SOUTH);
        content.add(splitter, BorderLayout.CENTER);
        return content;
    }

    private JComponent changesToolbar() {
        DefaultActionGroup group = new DefaultActionGroup();
        group.add(new DumbAwareToggleAction("Group by Schema Structure",
                "Show each change inside the records, arrays, maps and unions around it", AllIcons.Actions.ShowAsTree) {
            @Override
            public boolean isSelected(@NotNull AnActionEvent e) {
                return settings.groupByStructure();
            }

            @Override
            public void setSelected(@NotNull AnActionEvent e, boolean selected) {
                groupByStructure(selected);
                tabs.setSelectedIndex(1); // The only tab it affects.
            }

            @Override
            public @NotNull ActionUpdateThread getActionUpdateThread() {
                return ActionUpdateThread.EDT;
            }
        });
        group.add(treeAction("Expand All", AllIcons.Actions.Expandall, changeTree::expandAll));
        group.add(treeAction("Collapse All", AllIcons.Actions.Collapseall, changeTree::collapseAll));
        ActionToolbar toolbar = ActionManager.getInstance().createActionToolbar("SchemaTrace", group, true);
        toolbar.setTargetComponent(this);
        return toolbar.getComponent();
    }

    private DumbAwareAction treeAction(String text, Icon icon, Runnable action) {
        return new DumbAwareAction(text, null, icon) {
            @Override
            public void actionPerformed(@NotNull AnActionEvent e) {
                action.run();
            }

            @Override
            public void update(@NotNull AnActionEvent e) {
                // During a search every group is open and stays open.
                e.getPresentation().setEnabled(settings.groupByStructure() && query().isEmpty());
            }

            @Override
            public @NotNull ActionUpdateThread getActionUpdateThread() {
                return ActionUpdateThread.EDT;
            }
        };
    }

    /** Changes only how the result is shown, and is remembered for this project. */
    void groupByStructure(boolean group) {
        settings.setGroupByStructure(group);
        showLines();
    }

    private static JPanel row(JComponent... components) {
        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, JBUI.scale(8), JBUI.scale(2)));
        row.setAlignmentX(LEFT_ALIGNMENT);
        for (JComponent component : components) {
            row.add(component);
        }
        return row;
    }

    /** Labels can show names from project files, which must never be read as HTML. */
    private static JBLabel plainLabel() {
        JBLabel label = new JBLabel();
        label.putClientProperty("html.disable", true);
        return label;
    }

    private void listen() {
        EditorFactory.getInstance().getEventMulticaster().addDocumentListener(new DocumentListener() {
            @Override
            public void documentChanged(@NotNull DocumentEvent event) {
                if (candidate != null && candidate.equals(FileDocumentManager.getInstance().getFile(event.getDocument()))) {
                    markOutOfDate();
                    typing.cancelAllRequests();
                    typing.addRequest(SchemaTracePanel.this::refresh, TYPING_PAUSE_MS);
                }
            }
        }, this);
        var connection = project.getMessageBus().connect(this);
        connection.subscribe(FileEditorManagerListener.FILE_EDITOR_MANAGER, new FileEditorManagerListener() {
            @Override
            public void selectionChanged(@NotNull FileEditorManagerEvent event) {
                VirtualFile file = event.getNewFile();
                if (file != null && isSchema(file) && !file.equals(candidate)) {
                    candidate = file;
                    refresh();
                }
            }
        });
        connection.subscribe(VirtualFileManager.VFS_CHANGES, new BulkFileListener() {
            @Override
            public void after(@NotNull List<? extends @NotNull VFileEvent> events) {
                String policyPath = projectFolder == null ? null : projectFolder.getPath() + "/" + PolicyFile.NAME;
                if (events.stream().anyMatch(event -> event.getPath().equals(policyPath)
                        || candidate != null && candidate.equals(event.getFile()))) {
                    refresh();
                } else if (events.stream().anyMatch(event -> movesReference(event.getPath()))) {
                    recheck();
                }
            }
        });
        ApplicationManager.getApplication().getMessageBus().connect(this)
                .subscribe(ApplicationActivationListener.TOPIC, new ApplicationActivationListener() {
                    @Override
                    public void applicationActivated(@NotNull IdeFrame frame) {
                        recheck();
                    }
                });
    }

    /** Commits, new tags and branch switches can move a reference without changing the open file. */
    private static boolean movesReference(String path) {
        int git = path.indexOf("/.git/");
        return git >= 0 && (path.endsWith("/HEAD") || path.endsWith("/packed-refs") || path.indexOf("/refs/", git) >= 0);
    }

    private static boolean isSchema(VirtualFile file) {
        return file.isInLocalFileSystem() && !file.isDirectory() && "avsc".equalsIgnoreCase(file.getExtension());
    }

    /**
     * For events that may have moved a Git reference. The old verdict is taken down at once, since it may no longer hold. A check
     * that is already running starts again, since it may have read the reference before it moved.
     */
    void recheck() {
        if (!disposed && candidate != null) {
            markOutOfDate();
            verdictLabel.setText("Rechecking…");
            start();
        }
    }

    void refresh() {
        if (!disposed) {
            markOutOfDate();
            start();
        }
    }

    /** From here until a new result arrives, nothing on screen may be read as the answer for the current text. */
    private void markOutOfDate() {
        current = false;
        generation.incrementAndGet();
        verdictLabel.setIcon(AllIcons.Process.Step_1);
        verdictLabel.setText("Checking…");
        directionsLabel.setText(" ");
        scopeLabel.setText(" ");
        fallback.setVisible(false);
        table.setEnabled(false);
        lines.setEnabled(false);
        changes.setEnabled(false);
        changeTree.setEnabled(false);
    }

    private void start() {
        typing.cancelAllRequests(); // This run reads the latest text anyway.
        // The UI thread does not always hold the read lock, such as while the tool window is first opening.
        String text = ApplicationManager.getApplication().runReadAction((Computable<String>) () -> {
            Document document = candidate == null || !candidate.isValid()
                    ? null : FileDocumentManager.getInstance().getDocument(candidate);
            return document == null ? null : document.getText();
        });
        if (text == null) {
            outcome = null;
            tableModel.show(null);
            showLines();
            verdictLabel.setIcon(null);
            verdictLabel.setText("Open an .avsc file to check it");
            candidateLabel.setText("");
            showInputs(false);
            return;
        }
        showInputs(true);
        int run = generation.incrementAndGet();
        Optional<Path> git = GitExecutable.find(EnvironmentUtil.getEnvironmentMap());
        boolean trusted = TrustedProjects.isProjectTrusted(project);
        Check.Request request = new Check.Request(candidate.toNioPath(), text,
                projectFolder == null ? null : projectFolder.toNioPath().resolve(PolicyFile.NAME), chosen,
                settings.single(), settings.several(),
                trusted && git.isPresent() ? new GitBaselineReader(git.get(), GIT_TIMEOUT) : null,
                trusted ? "The git command was not found." : "Git is not run in projects you have not trusted.");
        AppExecutorUtil.getAppExecutorService().execute(() -> {
            Check.Outcome checked = null;
            try {
                checked = Check.run(request, () -> disposed || run != generation.get());
            } catch (RuntimeException | StackOverflowError e) {
                LOG.warn("The schema check failed", e);
            }
            Check.Outcome finished = checked;
            ApplicationManager.getApplication().invokeLater(() -> {
                if (!disposed && run == generation.get()) {
                    show(finished);
                }
            }, project.getDisposed());
        });
    }

    /** Without a schema nothing has been read, not even the policy file, so there is nothing to choose or save yet. */
    private void showInputs(boolean shown) {
        policyRow.setVisible(shown);
        versionsRow.setVisible(shown);
    }

    private void show(@Nullable Check.Outcome checked) {
        boolean same = checked != null && checked.equals(outcome);
        outcome = checked;
        if (!same) { // Otherwise the selected version and the scroll position stay as they are.
            tableModel.show(checked);
        }
        if (checked == null) {
            current = false;
            showLines();
            verdictLabel.setIcon(AllIcons.General.QuestionDialog);
            verdictLabel.setText("UNKNOWN: the check could not be completed. See the IDE log.");
            return;
        }
        current = true;
        table.setEnabled(true);
        lines.setEnabled(true);
        changes.setEnabled(true);
        changeTree.setEnabled(true);
        showControls(checked);
        showVerdict(checked.result());
        fallback.setVisible(checked.noMainBranch());
        if (!same) {
            showLines();
        }
    }

    private void showControls(Check.Outcome checked) {
        Optional<CompatibilityPolicy> policy = checked.result().policy();
        boolean transitive = policy.map(CompatibilityPolicy::transitive).orElse(false);
        updatingControls = true;
        try {
            policyBox.setSelectedItem(policy.orElse(null));
            List<String> items = new ArrayList<>(List.of("HEAD"));
            items.addAll(checked.references());
            if (!transitive && settings.single().isEmpty()) {
                String used = checked.sources().getFirst().reference();
                // Show the default, unless the user has started to type another reference.
                if (Objects.equals(baselineBox.getEditor().getItem(), shownDefault)) {
                    baselineBox.setSelectedItem(used);
                    shownDefault = used;
                }
            }
            // Leave the field alone while the user may be typing in it or has its list open.
            if (!baselineBox.isPopupVisible() && !items.equals(items(baselineBox))) {
                Object text = baselineBox.getEditor().getItem();
                baselineBox.setModel(new DefaultComboBoxModel<>(items.toArray(String[]::new)));
                baselineBox.setSelectedItem(text);
            }
        } finally {
            updatingControls = false;
        }
        baselineBox.setVisible(!transitive);
        versionsButton.setVisible(transitive);
        comparedWith.setText(!transitive ? "Compare with:" : checked.foundIn() != null
                ? "Versions: all on " + checked.foundIn() + " and in tags" : "Versions: " + checked.sources().size() + " chosen by you");
        candidateLabel.setText("Checking " + checked.file().getFileName() + " as it is in the editor");

        boolean unsaved = policy.isPresent() && !policy.equals(checked.saved());
        saveButton.setEnabled(unsaved && projectFolder != null);
        policyNote.setText(checked.policyFileUnclear() && chosen.isEmpty()
                ? PolicyFile.NAME + " has no policy SchemaTrace recognises"
                : policy.isEmpty() ? "No policy is assumed"
                : !unsaved ? "Team policy from " + PolicyFile.NAME + ", not read from a Schema Registry"
                : checked.saved().map(team -> "Only for you, until the project closes. The team's file says " + team)
                        .orElse("Only for you, until the project closes"));
    }

    private static List<String> items(ComboBox<String> box) {
        List<String> items = new ArrayList<>();
        for (int i = 0; i < box.getItemCount(); i++) {
            items.add(box.getItemAt(i));
        }
        return items;
    }

    private void showVerdict(HistoryResult result) {
        long risks = result.versions().stream()
                .flatMap(version -> version.result().analysis().warnings().stream()).distinct().count();
        String policy = result.policy().map(each -> each + ": ").orElse("");
        String text = switch (result.verdict()) {
            case NOT_CONFIGURED -> "NOT CONFIGURED: choose the policy your team requires";
            case UNKNOWN -> result.versions().isEmpty()
                    ? policy + "UNKNOWN. No earlier version was found in Git" : policy + "UNKNOWN";
            default -> policy + Words.of(result.verdict());
        };
        verdictLabel.setText(text + (risks == 0 ? "" : ", with " + risks + (risks == 1 ? " semantic risk" : " semantic risks")));
        verdictLabel.setIcon(icon(result.verdict(), risks > 0));
        directionsLabel.setText("Backward: " + Words.of(result.backward()) + "   ·   Forward: " + Words.of(result.forward())
                + "   ·   Full: " + Words.of(result.full())
                + (result.versions().isEmpty() ? "" : "   ·   " + result.versions().getFirst().result().analysis().engine()));
        scopeLabel.setText(scope(result));
    }

    private static Icon icon(PolicyResult.Verdict verdict, boolean risks) {
        return switch (verdict) {
            case PASS -> risks ? AllIcons.General.Warning : AllIcons.General.InspectionsOK;
            case FAIL -> AllIcons.General.Error;
            case UNKNOWN -> AllIcons.General.QuestionDialog;
            case NOT_ENFORCED, NOT_CONFIGURED -> AllIcons.General.Information;
        };
    }

    /** A verdict always names what it covers, and never more than that. */
    private String scope(HistoryResult result) {
        if (result.versions().isEmpty()) {
            return "No versions were checked.";
        }
        String versions = outcome.sources().size() > MAX_NAMED_VERSIONS
                ? "the " + outcome.sources().size() + " versions listed below"
                : outcome.sources().stream().map(SchemaTracePanel::describe).collect(Collectors.joining(", "));
        // After a commit, HEAD holds the same text. A pass then says nothing about the change the user has in mind.
        String unchanged = outcome.sources().stream()
                .filter(source -> source.text() != null && source.text().replace("\r\n", "\n").equals(outcome.candidate()))
                .map(Check.Source::reference)
                .collect(Collectors.joining(", "));
        return "Checked only against " + versions + ". " + (outcome.foundIn() == null ? "Other versions"
                : "Versions not in this file's history on " + outcome.foundIn() + " or in local tags") + ", and any Schema Registry, were not checked."
                + (unchanged.isEmpty() ? "" : " The schema is identical to " + unchanged + ".");
    }

    private static String describe(Check.Source source) {
        if (source.commit() == null) {
            return source.reference() + " (not read)";
        }
        return source.commit().startsWith(source.reference())
                ? source.reference() : source.reference() + " (" + Words.shortCommit(source.commit()) + ")";
    }

    private String query() {
        return search.getText().trim();
    }

    /** A search narrows the lines only. The verdict, the table and the group summaries always cover everything. */
    private void showLines() {
        boolean structure = settings.groupByStructure();
        ((CardLayout) changeViews.getLayout()).show(changeViews, String.valueOf(structure));
        List<Line> problems = new ArrayList<>();
        List<Line> differences = new ArrayList<>();
        HistoryResult result = outcome == null ? null : outcome.result();
        int selected = table.getSelectedRow();
        for (int i = 0; result != null && i < result.versions().size(); i++) {
            if (selected < 0 || selected == i) {
                problems.addAll(Line.of(result, i));
                differences.addAll(Line.changes(result, i));
            }
        }
        // What decides a FAIL comes first, whichever version it is about.
        problems.sort(Comparator.comparing(line -> line.category() != Line.Category.VIOLATION));
        fill(lineModel, lines, 0, "Problems", problems, "No problems found in the versions checked");
        fill(changeModel, changes, 1, "All Changes", differences,
                "No changes to fields or types. Documentation and custom properties are not compared");
        changeTree.getEmptyText().setText(changes.getEmptyText().getText());
        changeTree.show(structure ? differences : List.of(), version -> outcome.result().versions().get(version).label(), query());
    }

    private void fill(DefaultListModel<Line> model, WrappingLineList list, int tab, String title, List<Line> all, String whenNone) {
        List<Line> found = all.stream().filter(line -> line.matches(query())).toList();
        List<Line> shown = new ArrayList<>(found.subList(0, Math.min(MAX_LINES, found.size())));
        if (shown.size() < found.size()) {
            String more = (found.size() - shown.size()) + " more are not shown. Select a version in the table, or search for a field.";
            shown.add(new Line(Line.Category.OTHER_BREAK, more, more, null, List.of(), 0, null, null));
        }
        model.clear();
        model.addAll(shown);
        boolean none = outcome == null || outcome.result().versions().isEmpty();
        list.getEmptyText().setText(outcome == null ? "" : none ? "No versions checked" : all.isEmpty() ? whenNone
                : "None of the " + all.size() + " lines here is about a field path containing “" + query() + "”");
        tabs.setTitleAt(tab, outcome == null ? title
                : title + " (" + (found.size() == all.size() ? "" : found.size() + " of ") + all.size() + ")");
    }

    /** Lines belong to the text that was checked, so navigation waits for an up-to-date result. */
    void navigate(Line line) {
        if (!current || line.position() == null) {
            return;
        }
        VirtualFile file = candidate;
        if (line.reader() == Direction.FORWARD) {
            Check.Source source = outcome.sources().get(line.version());
            LightVirtualFile old = new LightVirtualFile(candidate.getNameWithoutExtension() + " at " + source.reference()
                    .replace('/', '-') + " (" + Words.shortCommit(source.commit()) + ").avsc", candidate.getFileType(), source.text());
            old.setWritable(false);
            file = old;
        }
        new OpenFileDescriptor(project, file, line.position().line() - 1, line.position().column() - 1).navigate(true);
    }

    void choosePolicy(CompatibilityPolicy policy) {
        chosen = Optional.of(policy);
        refresh();
    }

    void chooseBaseline(String reference) {
        if (!reference.equals(settings.single())) {
            settings.setSingle(reference);
            refresh();
        }
    }

    void chooseVersions(List<String> references) {
        settings.setSeveral(references);
        refresh();
    }

    /** The only place a project file is written, and only from the button. */
    void savePolicy() {
        if (projectFolder == null || outcome == null || outcome.result().policy().isEmpty()) {
            return;
        }
        CompatibilityPolicy policy = outcome.result().policy().get();
        try {
            WriteCommandAction.writeCommandAction(project).withName("Save Compatibility Policy").run(() -> {
                VirtualFile file = projectFolder.findOrCreateChildData(this, PolicyFile.NAME);
                VfsUtil.saveText(file, PolicyFile.update(VfsUtilCore.loadText(file), policy));
            });
            chosen = Optional.empty();
            refresh();
        } catch (IOException e) {
            policyNote.setText("The policy could not be saved to " + PolicyFile.NAME);
        }
    }

    @TestOnly
    Check.Outcome outcome() {
        return current ? outcome : null;
    }

    @TestOnly
    String verdict() {
        return verdictLabel.getText();
    }

    @TestOnly
    String scope() {
        return scopeLabel.getText();
    }

    @TestOnly
    String policyNote() {
        return policyNote.getText();
    }

    @TestOnly
    List<Line> lines() {
        return java.util.Collections.list(lineModel.elements());
    }

    @TestOnly
    List<Line> changes() {
        return java.util.Collections.list(changeModel.elements());
    }

    @TestOnly
    ChangeTree changeTree() {
        return changeTree;
    }

    @TestOnly
    SearchTextField search() {
        return search;
    }

    @TestOnly
    String tabTitle(int tab) {
        return tabs.getTitleAt(tab);
    }

    @TestOnly
    boolean fallbackShown() {
        return fallback.isVisible();
    }

    @TestOnly
    JBTable table() {
        return table;
    }

    @Override
    public void dispose() {
        disposed = true;
    }
}
