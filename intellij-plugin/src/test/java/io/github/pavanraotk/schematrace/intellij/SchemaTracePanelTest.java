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

    public void testListsEveryChangeAndMarksHarmlessOnes() throws Exception {
        panel.choosePolicy(CompatibilityPolicy.FORWARD);
        type(change("add-merchant-id").replace("{\"name\": \"paymentId\"", "{\"name\": \"note\", \"type\": \"string\", \"default\": \"\"},\n"
                + "    {\"name\": \"paymentId\""));
        await();
        assertEquals(PolicyResult.Verdict.PASS, verdict());
        List<String> changes = panel.changes().stream().map(Line::text).toList();
        assertEquals(changes.toString(), 2, changes.size());
        assertTrue(changes.toString(), changes.get(0).startsWith("HEAD: Harmless. PaymentSettled.note: Field added with a default value."));
        assertTrue(changes.toString(), changes.get(1).startsWith("HEAD: Breaks BACKWARD, which the policy does not require. "
                + "PaymentSettled.merchantId: Field added without a default value."));

        type(change("remove-reference"));
        await();
        Line removed = panel.changes().getFirst();
        assertTrue(removed.text(), removed.text().startsWith("HEAD: Harmless. PaymentSettled.reference: Field removed."));
        assertEquals("A removed field is only in the old version", Direction.FORWARD, removed.reader());

        panel.chooseBaseline("no-such-tag");
        await();
        assertTrue("An unread version must not look unchanged", panel.changes().getFirst().text().contains("Unknown."));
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
