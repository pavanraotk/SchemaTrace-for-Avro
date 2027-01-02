package io.github.pavanraotk.schematrace.intellij;

import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.github.pavanraotk.schematrace.core.CompatibilityPolicy;
import io.github.pavanraotk.schematrace.core.Direction;
import io.github.pavanraotk.schematrace.core.PolicyFile;
import io.github.pavanraotk.schematrace.core.PolicyResult;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Runs the tool window against a real Git repository holding the payments example. */
public class SchemaTracePanelTest extends BasePlatformTestCase {

    private static final Path EXAMPLES = Path.of(System.getProperty("schematrace.examples"), "payments");
    private static final String SCHEMA = "src/main/avro/PaymentSettled.avsc";

    private Path repository;
    private VirtualFile folder;
    private VirtualFile schema;
    private SchemaTracePanel panel;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        repository = FileUtil.createTempDirectory("schematrace", null).toPath().toRealPath();
        Path file = repository.resolve(SCHEMA);
        Files.createDirectories(file.getParent());
        git("init", "--quiet", "--initial-branch=main");
        for (String version : List.of("v1", "v2", "v3", "v4")) {
            Files.copy(EXAMPLES.resolve("history/" + version + ".avsc"), file,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            git("add", SCHEMA);
            git("commit", "--quiet", "-m", version);
            git("tag", version);
        }
        folder = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(repository);
        schema = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(file);
        FileEditorManager.getInstance(getProject()).openFile(schema, true);
        new BaselineSettings(getProject()).setSingle("HEAD");
        new BaselineSettings(getProject()).setSeveral(List.of());
        panel = open();
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            if (panel != null) {
                Disposer.dispose(panel);
            }
            FileDocumentManager.getInstance().reloadFromDisk(document());
            FileEditorManager.getInstance(getProject()).closeFile(schema);
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    public void testAsksForAPolicyAndAssumesNone() {
        await();
        assertEquals(PolicyResult.Verdict.NOT_CONFIGURED, verdict());
        assertTrue(panel.verdict(), panel.verdict().startsWith("NOT CONFIGURED"));
        assertFalse(Files.exists(repository.resolve(PolicyFile.NAME)));
    }

    public void testRemovingCurrencyPassesAgainstV4ButFailsAgainstV1() throws Exception {
        type(change("remove-currency"));
        panel.choosePolicy(CompatibilityPolicy.FORWARD);
        panel.chooseBaseline("v4");
        await();
        assertEquals(PolicyResult.Verdict.PASS, verdict());
        assertTrue(panel.scope(), panel.scope().startsWith("Checked only against v4 ("));
        assertTrue(panel.scope(), panel.scope().contains("any Schema Registry, were not checked"));

        panel.chooseBaseline("v1");
        await();
        assertEquals(PolicyResult.Verdict.FAIL, verdict());
        assertTrue(panel.lines().getFirst().text(), panel.lines().getFirst().text().contains("currency"));
    }

    public void testTransitivePolicyShowsEachVersion() throws Exception {
        type(change("remove-currency").replace("\"scale\": 2", "\"scale\": 4"));
        panel.choosePolicy(CompatibilityPolicy.FORWARD_TRANSITIVE);
        await();
        assertEquals("Found without being chosen", "main", panel.outcome().foundIn());
        assertEquals(PolicyResult.Verdict.FAIL, verdict());
        List<String> rows = new ArrayList<>();
        for (int row = 0; row < panel.table().getRowCount(); row++) {
            rows.add(panel.table().getValueAt(row, 0) + " " + panel.table().getValueAt(row, 5));
        }
        assertEquals(List.of("v4 PASS", "v3 PASS", "v2 FAIL", "v1 FAIL"), rows);
        assertTrue("The reason for the FAIL comes first", panel.lines().getFirst().text().startsWith("v2: FORWARD_TRANSITIVE"));
        for (String version : List.of("v4 (", "v3 (", "v2 (", "v1 (")) {
            assertTrue(panel.scope(), panel.scope().contains(version));
        }

        panel.chooseVersions(List.of("v4"));
        await();
        assertEquals("The user's choice replaces what was found", PolicyResult.Verdict.PASS, verdict());
        assertNull(panel.outcome().foundIn());

        panel.chooseVersions(List.of("v4", "no-such-tag"));
        await();
        assertEquals(PolicyResult.Verdict.UNKNOWN, verdict());
        assertTrue(panel.scope(), panel.scope().contains("no-such-tag (not read)"));
    }

    public void testASchemaWithNoHistoryIsNotAPass() throws Exception {
        Path added = Files.copy(repository.resolve(SCHEMA), repository.resolve("New.avsc"));
        VirtualFile file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(added);
        FileEditorManager.getInstance(getProject()).openFile(file, true);
        try {
            panel.choosePolicy(CompatibilityPolicy.FULL_TRANSITIVE);
            await();
            assertEquals(added, panel.outcome().file());
            assertEquals(PolicyResult.Verdict.UNKNOWN, verdict());
            assertEquals("No versions were checked.", panel.scope());
        } finally {
            FileEditorManager.getInstance(getProject()).closeFile(file);
        }
    }

    public void testAShallowCloneCannotPass() throws Exception {
        git("commit", "--quiet", "--allow-empty", "-m", "later");
        String head = git("rev-parse", "HEAD~1");
        for (String tag : List.of("v1", "v2", "v3")) {
            git("tag", "-d", tag);
        }
        Files.writeString(repository.resolve(".git/shallow"), head + "\n");
        panel.choosePolicy(CompatibilityPolicy.FORWARD_TRANSITIVE);
        await();
        assertEquals(PolicyResult.Verdict.UNKNOWN, verdict());
        assertTrue(panel.scope(), panel.scope().contains("v4 (") && panel.scope().contains("Other versions (not read)"));
    }

    public void testComparesWithTheMainBranchByDefault() throws Exception {
        new BaselineSettings(getProject()).setSingle("");
        git("switch", "--quiet", "-c", "feature");
        type(change("remove-channel"));
        FileDocumentManager.getInstance().saveAllDocuments();
        git("commit", "--quiet", "-am", "Remove the channel");
        panel.choosePolicy(CompatibilityPolicy.FORWARD);
        await();
        assertEquals("main", panel.outcome().sources().getFirst().reference());
        assertEquals("Committing on a branch must not hide the break", PolicyResult.Verdict.FAIL, verdict());
    }

    public void testWarnsAboutADecimalScaleEvenWhenThePolicyPasses() throws Exception {
        type(change("change-amount-scale"));
        panel.choosePolicy(CompatibilityPolicy.FULL);
        await();
        assertEquals(PolicyResult.Verdict.PASS, verdict());
        assertTrue(panel.verdict(), panel.verdict().contains("1 semantic risk"));
        assertTrue(panel.lines().stream().anyMatch(line -> line.text().contains("Semantic risk at")));
    }

    public void testListsEveryChangeAndMarksCompatibleOnes() throws Exception {
        panel.choosePolicy(CompatibilityPolicy.FORWARD);
        type(change("add-merchant-id").replace("{\"name\": \"paymentId\"", "{\"name\": \"note\", \"type\": \"string\", \"default\": \"\"},\n"
                + "    {\"name\": \"paymentId\""));
        await();
        assertEquals(PolicyResult.Verdict.PASS, verdict());
        List<String> changes = panel.changes().stream().map(Line::text).toList();
        assertEquals(changes.toString(), 2, changes.size());
        assertTrue(changes.toString(), changes.get(0).startsWith("HEAD: Compatible — no known semantic risk. PaymentSettled.note: Field added with a default value."));
        assertTrue(changes.toString(), changes.get(1).startsWith("HEAD: Breaks BACKWARD, which the policy does not require. "
                + "PaymentSettled.merchantId: Field added without a default value."));

        type(change("remove-reference"));
        await();
        Line removed = panel.changes().getFirst();
        assertTrue(removed.text(), removed.text().startsWith("HEAD: Compatible — no known semantic risk. PaymentSettled.reference: Field removed."));
        assertEquals("A removed field is only in the old version", Direction.FORWARD, removed.reader());

        panel.chooseBaseline("no-such-tag");
        await();
        assertTrue("An unread version must not look unchanged", panel.changes().getFirst().text().contains("Unknown."));
    }

    public void testSearchNarrowsTheLinesButNotTheVerdict() throws Exception {
        type(change("remove-channel").replace("\"scale\": 2", "\"scale\": 4"));
        panel.choosePolicy(CompatibilityPolicy.FORWARD);
        panel.chooseBaseline("v4");
        await();
        assertEquals("All Changes (2)", panel.tabTitle(1));

        panel.search().setText("AMOUNT");
        assertEquals("All Changes (1 of 2)", panel.tabTitle(1));
        assertEquals("Problems (1 of 2)", panel.tabTitle(0));
        assertTrue(panel.changes().getFirst().text(), panel.changes().getFirst().text().contains("PaymentSettled.amount"));
        assertEquals(PolicyResult.Verdict.FAIL, verdict());
        assertTrue(panel.verdict(), panel.verdict().startsWith("FORWARD: FAIL"));

        panel.search().setText("no such field");
        assertEquals("All Changes (0 of 2)", panel.tabTitle(1));
        panel.search().setText("");
        assertEquals("All Changes (2)", panel.tabTitle(1));

        panel.search().setText("channel");
        panel.chooseBaseline("no-such-tag");
        await();
        assertTrue("A search must not hide that nothing was checked", panel.changes().getFirst().text().contains("Unknown."));
    }

    public void testGroupsChangesByStructureAndSummarisesClosedGroups() throws Exception {
        type(change("remove-channel").replace("\"scale\": 2", "\"scale\": 4"));
        panel.choosePolicy(CompatibilityPolicy.FORWARD_TRANSITIVE);
        await();
        panel.groupByStructure(true);
        ChangeTree tree = panel.changeTree();
        List<String> closed = rows(tree);
        assertEquals(closed.toString(), 4, closed.size());
        assertEquals("v4 (1 breaking · 1 semantic risk)", closed.getFirst());

        panel.search().setText("channel");
        assertTrue("A search opens closed groups: " + rows(tree), rows(tree).stream().anyMatch(row -> row.startsWith("channel: Breaks FORWARD")));
        assertTrue(rows(tree).toString(), rows(tree).stream().noneMatch(row -> row.startsWith("amount")));
        assertTrue("A summary counts what a search hides", rows(tree).contains("v4 (1 breaking · 1 semantic risk)"));
        panel.search().setText("");
        assertEquals("The groups return to how they were", closed, rows(tree));

        tree.expandRow(0);
        List<String> open = rows(tree);
        assertTrue(open.toString(), open.stream().anyMatch(row -> row.startsWith("amount: Semantic risk")));
        panel.refresh();
        await();
        assertEquals("A new check keeps open groups open", open, rows(tree));
        tree.collapseAll();
        assertEquals(4, tree.getRowCount());
        tree.expandAll();
        assertTrue(tree.getRowCount() > open.size());

        Disposer.dispose(panel);
        panel = open();
        await();
        assertEquals("The view is remembered", 4, panel.changeTree().getRowCount());
        panel.groupByStructure(false);
    }

    public void testDoubleClickInTheStructureOpensTheOldVersion() throws Exception {
        type(change("remove-channel"));
        panel.choosePolicy(CompatibilityPolicy.FORWARD);
        panel.chooseBaseline("v4");
        await();
        panel.groupByStructure(true);
        ChangeTree tree = panel.changeTree();
        tree.setSize(1000, 600);
        int row = rows(tree).indexOf(rows(tree).stream().filter(each -> each.startsWith("channel: ")).findFirst().orElseThrow());
        var bounds = tree.getRowBounds(row);
        tree.dispatchEvent(new java.awt.event.MouseEvent(tree, java.awt.event.MouseEvent.MOUSE_CLICKED, System.currentTimeMillis(), 0,
                bounds.x + 5, bounds.y + 5, 2, false, java.awt.event.MouseEvent.BUTTON1));
        VirtualFile opened = FileDocumentManager.getInstance().getFile(
                FileEditorManager.getInstance(getProject()).getSelectedTextEditor().getDocument());
        try {
            assertTrue(opened.getName(), opened.getName().contains("v4"));
        } finally {
            FileEditorManager.getInstance(getProject()).closeFile(opened);
            panel.groupByStructure(false);
        }
    }

    private static List<String> rows(ChangeTree tree) {
        List<String> rows = new ArrayList<>();
        for (int row = 0; row < tree.getRowCount(); row++) {
            rows.add(tree.getPathForRow(row).getLastPathComponent().toString());
        }
        return rows;
    }

    public void testSaysWhenThereIsNoMainBranch() throws Exception {
        new BaselineSettings(getProject()).setSingle("");
        panel.choosePolicy(CompatibilityPolicy.FORWARD);
        await();
        assertFalse(panel.fallbackShown());

        git("branch", "-m", "main", "trunk");
        panel.refresh();
        await();
        assertEquals("HEAD", panel.outcome().sources().getFirst().reference());
        assertTrue(panel.fallbackShown());
        panel.choosePolicy(CompatibilityPolicy.FORWARD_TRANSITIVE);
        await();
        assertTrue(panel.fallbackShown());

        panel.chooseVersions(List.of("v4"));
        await();
        assertFalse("The user's own choice needs no warning", panel.fallbackShown());
        panel.choosePolicy(CompatibilityPolicy.FORWARD);
        panel.chooseBaseline("HEAD");
        await();
        assertFalse(panel.fallbackShown());
    }

    public void testHundredsOfVersionsStayResponsive() throws Exception {
        String text = Files.readString(repository.resolve(SCHEMA));
        StringBuilder fields = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            fields.append("{\"name\": \"extra").append(i).append("\", \"type\": \"string\", \"default\": \"\"},\n");
        }
        StringBuilder commits = new StringBuilder();
        for (int i = 0; i < 300; i++) {
            String version = text.replaceFirst("\\{", "{\"revision\": " + i + ",").replace("\r\n", "\n");
            commits.append("commit refs/heads/main\ncommitter T <t@example.invalid> ").append(1_800_000_000L + i).append(" +0000\ndata 1\nx\n")
                    .append(i == 0 ? "from refs/heads/main^0\n" : "").append("M 100644 inline ").append(SCHEMA).append("\ndata ")
                    .append(version.getBytes(StandardCharsets.UTF_8).length).append('\n').append(version).append('\n');
        }
        Path input = Files.writeString(repository.resolve("import.txt"), commits);
        Process process = new ProcessBuilder("git", "fast-import", "--quiet").directory(repository.toFile())
                .redirectInput(input.toFile()).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(output, 0, process.waitFor());

        type(text.replaceFirst("\"fields\": \\[", java.util.regex.Matcher.quoteReplacement("\"fields\": [" + fields)));
        panel.groupByStructure(true);
        panel.choosePolicy(CompatibilityPolicy.FORWARD_TRANSITIVE);
        await();
        assertEquals(304, panel.outcome().sources().size());
        assertEquals(PolicyResult.Verdict.PASS, verdict());
        assertTrue(panel.tabTitle(1), panel.changes().size() == 501 && panel.changes().getLast().text().contains("more are not shown"));

        long start = System.nanoTime();
        panel.groupByStructure(false);
        long flat = System.nanoTime();
        panel.groupByStructure(true);
        long tree = System.nanoTime();
        System.out.println("TIMING flat ms " + (flat - start) / 1_000_000 + ", structure ms " + (tree - flat) / 1_000_000
                + ", lines " + panel.tabTitle(1));
        panel.groupByStructure(false);
    }

    public void testSaysWhenNothingHasChanged() throws Exception {
        panel.choosePolicy(CompatibilityPolicy.FORWARD);
        await();
        assertTrue(panel.scope(), panel.scope().endsWith("The schema is identical to HEAD."));
        type(change("remove-currency"));
        await();
        assertFalse(panel.scope(), panel.scope().contains("identical"));
    }

    public void testFollowsUnsavedEditsAndNeverShowsAnOldResultAsCurrent() throws Exception {
        panel.choosePolicy(CompatibilityPolicy.FORWARD);
        await();
        assertEquals(PolicyResult.Verdict.PASS, verdict());

        type(change("remove-channel"));
        assertNull("The old result must not count as current", panel.outcome());
        assertEquals("Checking…", panel.verdict());
        await();
        assertEquals(PolicyResult.Verdict.FAIL, verdict());
        assertTrue("The edit is still unsaved", FileDocumentManager.getInstance().isFileModified(schema));

        type("{ not a schema");
        await();
        assertEquals(PolicyResult.Verdict.UNKNOWN, verdict());
    }

    public void testNoticesACommitThatLeavesTheFileAlone() throws Exception {
        // IntelliJ's Git support loads these files, which is what makes it report changes to them.
        VfsUtilCore.iterateChildrenRecursively(folder, null, file -> true);
        type(change("remove-channel"));
        FileDocumentManager.getInstance().saveAllDocuments();
        panel.choosePolicy(CompatibilityPolicy.FORWARD);
        await();
        assertEquals(PolicyResult.Verdict.FAIL, verdict());

        git("commit", "--quiet", "-am", "Remove the channel");
        VfsUtil.markDirtyAndRefresh(false, true, true, folder);
        PlatformTestUtil.waitWithEventsDispatching("The commit was not noticed",
                () -> panel.outcome() != null && verdict() == PolicyResult.Verdict.PASS, 20);
    }

    public void testTakesTheVerdictDownWhileAReferenceMayHaveMoved() throws Exception {
        type(change("remove-channel"));
        FileDocumentManager.getInstance().saveAllDocuments();
        panel.choosePolicy(CompatibilityPolicy.FORWARD);
        await();
        assertEquals(PolicyResult.Verdict.FAIL, verdict());
        panel.table().setRowSelectionInterval(0, 0);

        panel.recheck();
        assertNull("The old verdict must not count as current", panel.outcome());
        assertEquals("Rechecking…", panel.verdict());
        // Moves while that check is running, which must not be missed.
        git("commit", "--quiet", "-am", "Remove the channel");
        panel.recheck();
        await();
        assertEquals(PolicyResult.Verdict.PASS, verdict());

        panel.table().setRowSelectionInterval(0, 0);
        panel.recheck();
        await();
        assertTrue(panel.verdict(), panel.verdict().startsWith("FORWARD: PASS"));
        assertEquals("An unchanged result keeps the selection", 0, panel.table().getSelectedRow());
    }

    public void testWritesThePolicyOnlyWhenAsked() throws Exception {
        Path file = repository.resolve(PolicyFile.NAME);
        panel.choosePolicy(CompatibilityPolicy.FORWARD);
        await();
        assertFalse(Files.exists(file));
        assertTrue(panel.policyNote(), panel.policyNote().startsWith("Only for you"));

        panel.savePolicy();
        await();
        assertTrue(Files.readString(file).contains("policy=FORWARD"));
        assertTrue(panel.policyNote(), panel.policyNote().startsWith("Team policy from"));
        assertEquals("", git("diff", "--cached", "--name-only"));

        Disposer.dispose(panel);
        panel = open();
        await();
        assertEquals("Read again by a new window", CompatibilityPolicy.FORWARD, panel.outcome().result().policy().orElseThrow());
    }

    public void testAnUnclearPolicyFileIsNotGuessed() throws Exception {
        Files.writeString(repository.resolve(PolicyFile.NAME), "policy=FORWARDS\n");
        panel.refresh();
        await();
        assertEquals(PolicyResult.Verdict.NOT_CONFIGURED, verdict());
        assertTrue(panel.policyNote(), panel.policyNote().contains("no policy SchemaTrace recognises"));
    }

    public void testOpensTheOldVersionReadOnlyAtTheLine() throws Exception {
        type(change("remove-channel"));
        panel.choosePolicy(CompatibilityPolicy.FORWARD);
        panel.chooseBaseline("v4");
        await();
        Line line = panel.lines().getFirst();
        assertEquals(Direction.FORWARD, line.reader());
        assertNotNull(line.position());
        panel.navigate(line);
        var editor = FileEditorManager.getInstance(getProject()).getSelectedTextEditor();
        VirtualFile opened = FileDocumentManager.getInstance().getFile(editor.getDocument());
        try {
            assertTrue(opened.getName(), opened.getName().contains("v4"));
            assertFalse(opened.isWritable());
            assertEquals(line.position().line() - 1, editor.getCaretModel().getLogicalPosition().line);
        } finally {
            FileEditorManager.getInstance(getProject()).closeFile(opened);
        }
    }

    public void testNamesTheEngineVersionAndListsReferences() {
        await();
        assertTrue(panel.outcome().references().containsAll(List.of("v1", "v2", "v3", "v4")));
        String engine = panel.outcome().result().versions().getFirst().result().analysis().engine();
        assertTrue(engine, engine.matches(".*\\d+\\.\\d+\\.\\d+.*"));
    }

    private SchemaTracePanel open() {
        return new SchemaTracePanel(getProject(), folder);
    }

    private PolicyResult.Verdict verdict() {
        return panel.outcome().result().verdict();
    }

    private void await() {
        PlatformTestUtil.waitWithEventsDispatching("The check did not finish", () -> panel.outcome() != null, 20);
    }

    private Document document() {
        return FileDocumentManager.getInstance().getDocument(schema);
    }

    private void type(String text) {
        WriteCommandAction.runWriteCommandAction(getProject(), () -> document().setText(text.replace("\r\n", "\n")));
    }

    private static String change(String name) throws IOException {
        return Files.readString(EXAMPLES.resolve("changes/" + name + ".avsc"));
    }

    private String git(String... arguments) throws Exception {
        List<String> command = new ArrayList<>(List.of("git", "-c", "user.name=Test", "-c", "user.email=test@example.invalid",
                "-c", "commit.gpgsign=false", "-c", "tag.gpgsign=false", "-c", "core.autocrlf=false"));
        command.addAll(List.of(arguments));
        Process process = new ProcessBuilder(command).directory(repository.toFile()).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(process.waitFor(20, TimeUnit.SECONDS));
        assertEquals(output, 0, process.exitValue());
        return output.strip();
    }
}
