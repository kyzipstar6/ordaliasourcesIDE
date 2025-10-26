package app;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.DoubleProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.scene.layout.*;
import javafx.scene.text.Font;
import javafx.stage.FileChooser;
import javafx.stage.DirectoryChooser;
import javafx.stage.Stage;
import javafx.scene.image.*;
import javafx.collections.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.DecimalFormat;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class Code extends Application {

    // Editor state
    private TextArea editor;
    private Label statusLeft;
    private Label statusRight;
    private final ObjectProperty<File> currentFile = new SimpleObjectProperty<>();
    private final BooleanProperty dirty = new SimpleBooleanProperty(false);
    private final BooleanProperty wrapText = new SimpleBooleanProperty(false);
    private final DoubleProperty zoom = new SimpleDoubleProperty(1.0);

    // Terminal state
    private TextArea terminalOutput;
    private TextField terminalInput;
    private Button runBtn;
    private Button stopBtn;
    private Button clearBtn;
    private volatile Process currentProcess;
    private volatile OutputStreamWriter currentStdinWriter;
    private final ExecutorService ioPool = Executors.newCachedThreadPool();
    private BorderPane terminalPane;
    private SplitPane splitPane;
    private BorderPane projectPane;
    private TreeView<File> projectTree;
    private final ObjectProperty<File> projectRootDir = new SimpleObjectProperty<>();

    // Theme state
    private enum Theme { LIGHT, DARK }
    private final ObjectProperty<Theme> theme = new SimpleObjectProperty<>(Theme.LIGHT);

    private static final double MIN_ZOOM = 0.6;
    private static final double MAX_ZOOM = 2.0;
    private static final double ZOOM_STEP = 0.1;

    @Override
    public void start(Stage stage) {
        stage.setTitle("Ordalia Codespace");
	projectPane = buildProjectExplorer(stage);
        BorderPane root = new BorderPane();
	root.setLeft(projectPane);
        
        MenuBar menuBar = buildMenuBar(stage,root,projectPane);
        root.setTop(menuBar);
        // Project Explorer on the left
        

        // Editor
        editor = new TextArea();
        editor.setWrapText(false);
        editor.setFont(Font.font("Arial", 14)); 
        editor.textProperty().addListener((obs, o, n) -> { dirty.set(true); updateStatus(); });
        editor.caretPositionProperty().addListener((obs, o, n) -> updateStatus());
        editor.selectionProperty().addListener((obs, o, n) -> updateStatus());
        editor.setOnDragOver(e -> {
            if (e.getGestureSource() != editor && e.getDragboard().hasFiles()) {
                e.acceptTransferModes(TransferMode.COPY);
            }
            e.consume();
        });
        editor.setOnDragDropped(e -> {
            var db = e.getDragboard();
            boolean success = false;
            if (db.hasFiles()) {
                openFile(stage, db.getFiles().get(0));
                success = true;
            }
            e.setDropCompleted(success);
            e.consume();
        });

        // Editor style binding (depends on theme + zoom)
        editor.styleProperty().bind(Bindings.createStringBinding(() -> {
            boolean dark = theme.get() == Theme.DARK;
            String bg = dark ? "#1e1e1e" : "#ffffff";
            String fg = dark ? "#e0e0e0" : "#111111";
            double pts = 14 * zoom.get();
            return String.format("-fx-font-family: 'Consolas', 'Monospaced'; -fx-control-inner-background: %s; -fx-text-fill: %s; -fx-highlight-fill: #3574f0; -fx-highlight-text-fill: #ffffff; -fx-font-size: %.1fpt;",
                    bg, fg, pts);
        }, zoom, theme));

        // Terminal
        terminalPane = buildTerminalArea();

        // Split editor/terminal
        splitPane = new SplitPane();
        splitPane.setOrientation(Orientation.VERTICAL);
        splitPane.getItems().addAll(editor, terminalPane);
        splitPane.setDividerPositions(0.75);
        root.setCenter(splitPane);

        Region statusBar = buildStatusBar();
        root.setBottom(statusBar);

        Scene scene = new Scene(root, 1000, 700);
        attachAccelerators(scene);
        stage.setScene(scene);

        // Theme
        theme.addListener((obs, o, n) -> applyTheme(menuBar, statusBar));
        try{applyTheme(menuBar, statusBar);}catch(Exception ex){ex.printStackTrace();}

        // Initialize project root
        setProjectRoot(inferWorkingDirectory());

        stage.setOnCloseRequest(evt -> {
            if (!maybeSaveBeforeLosingChanges(stage)) {
                evt.consume();
                return;
            }
            Process p = currentProcess;
            if (p != null) p.destroyForcibly();
            ioPool.shutdownNow();
        });
		stage.getIcons().add(new Image("file:/code.png"));	
        updateTitle(stage);
	
        updateStatus();
        stage.show();
	try{customLoad(editor);}catch(Exception ex) {ex.printStackTrace();}
	stage.setOnCloseRequest(e.customSave(editor));
    }
	private void customSave(TextArea code){
	try{
		FileWriter wr = new FileWriter("files\\config");
		wr.write(String.join(ar.getFont().getFamily(), ar.getFont().getSize(), ";")));
	}catch(IOException e) {e.printStackTrace;}
	}
	private void customLoad(TextArea code){
	try{
		BufferedReader rd = new BufferedReader(new FileReader("files\\config"));
		String [] lns = rd.readLine().split(";");
		rd.close();
		code.setFont(Font.font(lns[0], Double.parseDouble(lns[1])));
	}catch(IOException e) {e.printStackTrace;}
	}

    private MenuBar buildMenuBar(Stage stage, BorderPane root, BorderPane explorer) {
        Menu file = new Menu("File");
        MenuItem newFile = new MenuItem("New");
        newFile.setAccelerator(new KeyCodeCombination(KeyCode.N, KeyCombination.CONTROL_DOWN));
        newFile.setOnAction(e -> doNew(stage));
        MenuItem open = new MenuItem("Open...");
        open.setAccelerator(new KeyCodeCombination(KeyCode.O, KeyCombination.CONTROL_DOWN));
        open.setOnAction(e -> doOpen(stage));
        MenuItem save = new MenuItem("Save");
        save.setAccelerator(new KeyCodeCombination(KeyCode.S, KeyCombination.CONTROL_DOWN));
        save.setOnAction(e -> doSave(stage));
        MenuItem saveAs = new MenuItem("Save As...");
        saveAs.setAccelerator(new KeyCodeCombination(KeyCode.S, KeyCombination.CONTROL_DOWN, KeyCombination.SHIFT_DOWN));
        saveAs.setOnAction(e -> doSaveAs(stage));
        MenuItem openFolder = new MenuItem("Open Folder...");
        openFolder.setOnAction(e -> doOpenFolder(stage));
        MenuItem exit = new MenuItem("Exit");
        exit.setAccelerator(new KeyCodeCombination(KeyCode.Q, KeyCombination.CONTROL_DOWN));
        exit.setOnAction(e -> { if (maybeSaveBeforeLosingChanges(stage)) Platform.exit(); });
        file.getItems().addAll(newFile, open, new SeparatorMenuItem(), save, saveAs, new SeparatorMenuItem(), exit);

        Menu edit = new Menu("Edit");
        MenuItem undo = new MenuItem("Undo");
        undo.setAccelerator(new KeyCodeCombination(KeyCode.Z, KeyCombination.CONTROL_DOWN));
        undo.setOnAction(e -> editor.undo());
        MenuItem redo = new MenuItem("Redo");
        redo.setAccelerator(new KeyCodeCombination(KeyCode.Y, KeyCombination.CONTROL_DOWN));
        redo.setOnAction(e -> editor.redo());
        MenuItem cut = new MenuItem("Cut");
        cut.setAccelerator(new KeyCodeCombination(KeyCode.X, KeyCombination.CONTROL_DOWN));
        cut.setOnAction(e -> editor.cut());
        MenuItem copy = new MenuItem("Copy");
        copy.setAccelerator(new KeyCodeCombination(KeyCode.C, KeyCombination.CONTROL_DOWN));
        copy.setOnAction(e -> editor.copy());
        MenuItem paste = new MenuItem("Paste");
        paste.setAccelerator(new KeyCodeCombination(KeyCode.V, KeyCombination.CONTROL_DOWN));
        paste.setOnAction(e -> editor.paste());
        MenuItem selectAll = new MenuItem("Select All");
        selectAll.setAccelerator(new KeyCodeCombination(KeyCode.A, KeyCombination.CONTROL_DOWN));
        selectAll.setOnAction(e -> editor.selectAll());
        MenuItem duplicateLine = new MenuItem("Duplicate Line");
        duplicateLine.setAccelerator(new KeyCodeCombination(KeyCode.D, KeyCombination.CONTROL_DOWN));
        duplicateLine.setOnAction(e -> doDuplicateLine());
        MenuItem copyLine = new MenuItem("Copy Line");
        copyLine.setOnAction(e -> doCopyLine());
        edit.getItems().addAll(undo, redo, new SeparatorMenuItem(), cut, copy, paste, new SeparatorMenuItem(), selectAll, duplicateLine, copyLine);

        Menu view = new Menu("View");
        CheckMenuItem toggleWrap = new CheckMenuItem("Word Wrap");
        toggleWrap.selectedProperty().bindBidirectional(wrapText);
        MenuItem zoomIn = new MenuItem("Zoom In");
        zoomIn.setAccelerator(new KeyCodeCombination(KeyCode.PLUS, KeyCombination.CONTROL_DOWN));
        zoomIn.setOnAction(e -> adjustZoom(+ZOOM_STEP));
        MenuItem zoomOut = new MenuItem("Zoom Out");
        zoomOut.setAccelerator(new KeyCodeCombination(KeyCode.MINUS, KeyCombination.CONTROL_DOWN));
        zoomOut.setOnAction(e -> adjustZoom(-ZOOM_STEP));
        MenuItem zoomReset = new MenuItem("Reset Zoom");
        zoomReset.setAccelerator(new KeyCodeCombination(KeyCode.DIGIT0, KeyCombination.CONTROL_DOWN));
        zoomReset.setOnAction(e -> zoom.set(1.0));
        RadioMenuItem lightTheme = new RadioMenuItem("Light Theme");
        RadioMenuItem darkTheme = new RadioMenuItem("Dark Theme");
        ToggleGroup tg = new ToggleGroup();
        lightTheme.setToggleGroup(tg);
        darkTheme.setToggleGroup(tg);
        lightTheme.setSelected(true);
        lightTheme.setOnAction(e -> theme.set(Theme.LIGHT));
        darkTheme.setOnAction(e -> theme.set(Theme.DARK));
        CheckMenuItem showTerminal = new CheckMenuItem("Show Terminal");
        showTerminal.setSelected(true);
        showTerminal.selectedProperty().addListener((obs, o, v) -> setTerminalVisible(v));
        CheckMenuItem explVisible = new CheckMenuItem("Show Project Explorer");
        explVisible.setSelected(true);
        explVisible.setOnAction(e->{
            showHideExplorer(explorer, root);
           if(root.getChildren().contains(explorer)) explVisible.setSelected(true);
            else explVisible.setSelected(false);

        });
        view.getItems().addAll(toggleWrap, showTerminal, explVisible, new SeparatorMenuItem(), lightTheme, darkTheme, new SeparatorMenuItem(), zoomIn, zoomOut, zoomReset);

        Menu run = new Menu("Run");
        MenuItem runActiveJava = new MenuItem("Run Active Java");
        runActiveJava.setAccelerator(new KeyCodeCombination(KeyCode.F5));
        runActiveJava.setOnAction(e -> runActiveJavaFile());
        MenuItem focusTerminal = new MenuItem("Focus Terminal");
        focusTerminal.setAccelerator(new KeyCodeCombination(KeyCode.BACK_QUOTE, KeyCombination.CONTROL_DOWN));
        focusTerminal.setOnAction(e -> terminalInput.requestFocus());
        MenuItem stopTask = new MenuItem("Stop Running Task");
        stopTask.setAccelerator(new KeyCodeCombination(KeyCode.F6));
        stopTask.setOnAction(e -> stopProcess());
        run.getItems().addAll(runActiveJava, focusTerminal, new SeparatorMenuItem(), stopTask);

        Menu help = new Menu("Help");
        MenuItem about = new MenuItem("About");
        about.setOnAction(e -> showAbout());
        help.getItems().add(about);

        file.getItems().add(1, openFolder);
        return new MenuBar(file, edit, view, run, help);
    }

    private Region buildStatusBar() {
        statusLeft = new Label("Ready");
        statusRight = new Label("");
        Label zoomLabel = new Label();
        zoomLabel.textProperty().bind(Bindings.createStringBinding(() -> new DecimalFormat("0% ").format(zoom.get()), zoom));
        ProgressBar spacerBar = new ProgressBar();
        spacerBar.setPrefWidth(0);
        spacerBar.setVisible(false);
        HBox.setHgrow(spacerBar, Priority.ALWAYS);
        HBox bar = new HBox(12, statusLeft, spacerBar, zoomLabel, new Separator(Orientation.VERTICAL), statusRight);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(4, 8, 4, 8));
        bar.setStyle("-fx-background-color: -fx-control-inner-background; -fx-border-color: -fx-box-border; -fx-border-width: 1 0 0 0;");
        return bar;
    }

    private BorderPane buildTerminalArea() {
        terminalOutput = new TextArea();
        terminalOutput.setEditable(false);
        terminalOutput.setWrapText(true);
        terminalOutput.setStyle("-fx-font-family: 'Consolas', 'Monospaced'; -fx-font-size: 12pt;");

        terminalInput = new TextField();
        terminalInput.setPromptText("Enter command... (e.g., javac My.java && java My)");
        terminalInput.setOnAction(e -> {
            String text = terminalInput.getText();
            if (text == null || text.isBlank()) return;
            if (currentProcess != null) {
                sendToProcess(text + System.lineSeparator());
                terminalInput.clear();
            } else {
                runCommand(text);
            }
        });

        runBtn = new Button("Run");
        runBtn.setOnAction(e -> { String cmd = terminalInput.getText(); if (cmd != null && !cmd.isBlank()) runCommand(cmd); });
        stopBtn = new Button("Stop");
        stopBtn.setOnAction(e -> stopProcess());
        stopBtn.setDisable(true);
        clearBtn = new Button("Clear");
        clearBtn.setOnAction(e -> terminalOutput.clear());

        HBox controls = new HBox(8, new Label("$"), terminalInput, runBtn, stopBtn, clearBtn);
        HBox.setHgrow(terminalInput, Priority.ALWAYS);
        controls.setPadding(new Insets(6));

        BorderPane pane = new BorderPane();
        pane.setCenter(terminalOutput);
        pane.setBottom(controls);
        pane.setPrefHeight(220);
        return pane;
    }

    private BorderPane buildProjectExplorer(Stage stage) {
        Label header = new Label("Project");
        Button btnRoot = new Button("Open Folder");
        btnRoot.setOnAction(e -> doOpenFolder(stage));
        Button btnRefresh = new Button("Refresh");
        btnRefresh.setOnAction(e -> refreshProjectTree());
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox toolbar = new HBox(6, header, spacer, btnRoot, btnRefresh);
        toolbar.setAlignment(Pos.CENTER_LEFT);
        toolbar.setPadding(new Insets(6));

        projectTree = new TreeView<>();
        projectTree.setShowRoot(true);
        projectTree.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2) {
                TreeItem<File> item = projectTree.getSelectionModel().getSelectedItem();
                if (item != null) {
                    File f = item.getValue();
                    if (f.isFile()) {
                        openFile((Stage) projectTree.getScene().getWindow(), f);
                    } else {
                        item.setExpanded(!item.isExpanded());
                    }
                }
            }
        });

        BorderPane pane = new BorderPane();
        pane.setTop(toolbar);
        pane.setCenter(projectTree);
        pane.setPrefWidth(260);
        return pane;
    }

    private void attachAccelerators(Scene scene) {
        scene.setOnKeyPressed(e -> {
            if (e.isControlDown()) {
                if (e.getCode() == KeyCode.EQUALS || e.getCode() == KeyCode.PLUS) { adjustZoom(+ZOOM_STEP); e.consume(); }
                else if (e.getCode() == KeyCode.MINUS) { adjustZoom(-ZOOM_STEP); e.consume(); }
                else if (e.getCode() == KeyCode.DIGIT0) { zoom.set(1.0); e.consume(); }
            }
        });
    }

    private void setTerminalVisible(boolean visible) {
        if (terminalPane == null || splitPane == null) return;
        if (visible && !splitPane.getItems().contains(terminalPane)) {
            splitPane.getItems().add(terminalPane);
            splitPane.setDividerPositions(0.75);
        } else if (!visible && splitPane.getItems().contains(terminalPane)) {
            splitPane.getItems().remove(terminalPane);
        }
    }

    private void adjustZoom(double delta) {
        double z = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoom.get() + delta));
        zoom.set(z);
        updateStatus();
    }

    private void doDuplicateLine() {
        int caret = editor.getCaretPosition();
        int start = getLineStart(caret);
        int end = getLineEnd(caret);
        String line = editor.getText(start, end);
        editor.insertText(end, System.lineSeparator() + line);
    }

    private void doCopyLine() {
        int caret = editor.getCaretPosition();
        int start = getLineStart(caret);
        int end = getLineEnd(caret);
        String line = editor.getText(start, end);
        ClipboardContent content = new ClipboardContent();
        content.putString(line);
        Clipboard.getSystemClipboard().setContent(content);
    }

    private int getLineStart(int caret) {
        String text = editor.getText();
        int start = text.lastIndexOf('\n', Math.max(0, caret - 1));
        return (start == -1) ? 0 : start + 1;
    }

    private int getLineEnd(int caret) {
        String text = editor.getText();
        int end = text.indexOf('\n', caret);
        return (end == -1) ? text.length() : end;
    }

    private void doNew(Stage stage) {
        if (!maybeSaveBeforeLosingChanges(stage)) return;
        editor.clear();
        currentFile.set(null);
        dirty.set(false);
        updateTitle(stage);
        updateStatus();
    }

    private void doOpen(Stage stage) {
        if (!maybeSaveBeforeLosingChanges(stage)) return;
        FileChooser fc = new FileChooser();
        fc.setTitle("Open File");
        setInitialDir(fc);
        File f = fc.showOpenDialog(stage);
        if (f != null) openFile(stage, f);
    }

    private void doOpenFolder(Stage stage) {
        DirectoryChooser dc = new DirectoryChooser();
        File base = projectRootDir.get() != null ? projectRootDir.get() : inferWorkingDirectory();
        if (base != null && base.isDirectory()) dc.setInitialDirectory(base);
        dc.setTitle("Open Folder");
        File folder = dc.showDialog(stage);
        if (folder != null && folder.isDirectory()) {
            setProjectRoot(folder);
        }
    }

    private void doSave(Stage stage) {
        File f = currentFile.get();
        if (f == null) doSaveAs(stage); else writeToFile(stage, f);
    }

    private void doSaveAs(Stage stage) {
        FileChooser fc = new FileChooser();
        fc.setTitle("Save File As");
        setInitialDir(fc);
        File f = fc.showSaveDialog(stage);
        if (f != null) writeToFile(stage, f);
    }

    private void setInitialDir(FileChooser fc) {
        File cf = currentFile.get();
        if (cf != null && cf.getParentFile() != null && cf.getParentFile().isDirectory()) fc.setInitialDirectory(cf.getParentFile());
        else {
            File userDir = new File(System.getProperty("user.dir", "."));
            if (userDir.isDirectory()) fc.setInitialDirectory(userDir);
        }
    }

    private boolean maybeSaveBeforeLosingChanges(Stage stage) {
        if (!dirty.get()) return true;
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION);
        alert.setTitle("Unsaved Changes");
        alert.setHeaderText("Do you want to save your changes?");
        alert.setContentText("Your changes will be lost if you don't save them.");
        ButtonType save = new ButtonType("Save", ButtonBar.ButtonData.YES);
        ButtonType dont = new ButtonType("Don't Save", ButtonBar.ButtonData.NO);
        ButtonType cancel = new ButtonType("Cancel", ButtonBar.ButtonData.CANCEL_CLOSE);
        alert.getButtonTypes().setAll(save, dont, cancel);
        Optional<ButtonType> res = alert.showAndWait();
        if (res.isPresent()) {
            if (res.get() == save) { doSave(stage); return !dirty.get(); }
            else if (res.get() == dont) { return true; }
        }
        return false;
    }

    private void openFile(Stage stage, File f) {
        try {
            String content = Files.readString(f.toPath(), StandardCharsets.UTF_8);
            editor.setText(content);
            editor.positionCaret(0);
            currentFile.set(f);
            dirty.set(false);
            updateTitle(stage);
            updateStatus();
            if (f.getParentFile() != null && f.getParentFile().isDirectory()) {
                setProjectRoot(f.getParentFile());
            }
        } catch (IOException ex) {
            showError("Could not open file", ex);
        }
    }

    private void writeToFile(Stage stage, File f) {
        try (BufferedWriter bw = Files.newBufferedWriter(f.toPath(), StandardCharsets.UTF_8)) {
            bw.write(editor.getText());
            currentFile.set(f);
            dirty.set(false);
            updateTitle(stage);
            updateStatus();
        } catch (IOException ex) {
            showError("Could not save file", ex);
        }
    }

    private void updateTitle(Stage stage) {
        String name = currentFile.get() == null ? "Untitled" : currentFile.get().getName();
        String mark = dirty.get() ? "*" : "";
        stage.setTitle(mark + name + " - Ordalia Codespace");
    }

    private void updateStatus() {
        int caret = editor.getCaretPosition();
        String text = editor.getText();
        int line = 1;
        int col = 1;
        for (int i = 0; i < Math.min(caret, text.length()); i++) {
            if (text.charAt(i) == '\n') { line++; col = 1; }
            else { col++; }
        }
        int lines = 1;
        for (int i = 0; i < text.length(); i++) if (text.charAt(i) == '\n') lines++;
        statusLeft.setText(String.format("Ln %d, Col %d | Lines %d | Chars %d", line, col, lines, text.length()));
        String fileName = currentFile.get() == null ? "Untitled" : currentFile.get().getName();
        statusRight.setText((dirty.get() ? "*" : "") + fileName);
    }

    private void showError(String msg, Exception ex) {
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.setTitle("Error");
        alert.setHeaderText(msg);
        String content = ex.getMessage() == null ? ex.toString() : ex.getMessage();
        alert.setContentText(content);
        alert.showAndWait();
    }

    private void showAbout() {
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        alert.setTitle("About");
        alert.setHeaderText("Ordalia Codespace");
        alert.setContentText("A minimal JavaFX codespace.\n" +
                "- Monospaced editor with wrap + zoom\n" +
                "- Open/Save + unsaved change prompts\n" +
                "- Built-in terminal and basic Run menu\n" +
                "- Light/Dark theme");
        alert.showAndWait();
    }

    // ---------- Terminal + Run ----------
    private void runCommand(String command) {
        if (currentProcess != null) { appendTerminal("A process is already running. Stop it first.\n"); return; }
        File workDir = inferWorkingDirectory();
        boolean isWindows = System.getProperty("os.name", "").toLowerCase().contains("win");
        ProcessBuilder pb = isWindows ? new ProcessBuilder("cmd.exe", "/c", command)
                                      : new ProcessBuilder("/bin/sh", "-lc", command);
        pb.directory(workDir);
        try {
            appendTerminal(String.format("[%s] $ %s\n", workDir.getAbsolutePath(), command));
            currentProcess = pb.start();
            currentStdinWriter = new OutputStreamWriter(currentProcess.getOutputStream(), StandardCharsets.UTF_8);
            stopBtn.setDisable(false);
            runBtn.setDisable(true);
            ioPool.submit(() -> streamToTerminal(currentProcess.getInputStream()));
            ioPool.submit(() -> streamToTerminal(currentProcess.getErrorStream()));
            ioPool.submit(() -> {
                try {
                    int code = currentProcess.waitFor();
                    Platform.runLater(() -> {
                        appendTerminal("\n[Process exited with code " + code + "]\n");
                        stopBtn.setDisable(true);
                        runBtn.setDisable(false);
                        currentProcess = null;
                        try { if (currentStdinWriter != null) currentStdinWriter.close(); } catch (IOException ignored) {}
                        currentStdinWriter = null;
                    });
                } catch (InterruptedException ignored) { }
            });
        } catch (IOException ex) {
            appendTerminal("Failed to start process: " + ex.getMessage() + "\n");
            currentProcess = null;
            try { if (currentStdinWriter != null) currentStdinWriter.close(); } catch (IOException ignored) {}
            currentStdinWriter = null;
            stopBtn.setDisable(true);
            runBtn.setDisable(false);
        }
    }

    private void stopProcess() {
        Process p = currentProcess;
        if (p != null) { p.destroy(); appendTerminal("[Sent terminate signal]\n"); }
    }

    private void sendToProcess(String text) {
        try {
            if (currentStdinWriter != null) { currentStdinWriter.write(text); currentStdinWriter.flush(); }
        } catch (IOException ex) {
            appendTerminal("[Failed to send input: " + ex.getMessage() + "]\n");
        }
    }

    private File inferWorkingDirectory() {
        File cf = currentFile.get();
        if (cf != null && cf.getParentFile() != null) return cf.getParentFile();
        return new File(System.getProperty("user.dir", "."));
    }

    private void streamToTerminal(InputStream in) {
        try (var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String ln = line + System.lineSeparator();
                Platform.runLater(() -> terminalOutput.appendText(ln));
            }
        } catch (IOException ignored) { }
    }

    private void appendTerminal(String text) { terminalOutput.appendText(text); }

    private void runActiveJavaFile() {
        File cf = currentFile.get();
        if (cf == null || !cf.getName().endsWith(".java")) { appendTerminal("Active file is not a .java source.\n"); return; }
        String className = cf.getName().substring(0, cf.getName().length() - 5);
        String pkg = extractPackage(editor.getText());
        String fqcn = (pkg == null || pkg.isBlank()) ? className : pkg + "." + className;
        File outDir = new File(inferWorkingDirectory(), ".out");
        if (!outDir.exists()) outDir.mkdirs();
        String javacCmd = String.format("javac -d %s %s", quote(outDir.getAbsolutePath()), quote(cf.getAbsolutePath()));
        String javaCmd = String.format("java -cp %s %s", quote(outDir.getAbsolutePath()), fqcn);
        runCommand(javacCmd + " && " + javaCmd);
    }

    private String quote(String s) { return s.contains(" ") ? '"' + s + '"' : s; }

    private String extractPackage(String source) {
        String[] lines = source.split("\r?\n");
        for (int i = 0; i < Math.min(lines.length, 20); i++) {
            String l = lines[i].trim();
            if (l.startsWith("package ") && l.endsWith(";")) {
                String name = l.substring(8, l.length() - 1).trim();
                if (!name.isEmpty()) return name;
            }
        }
        return null;
    }

    // ---------- Project Explorer ----------
    private void setProjectRoot(File dir) {
        if (dir == null) return;
        projectRootDir.set(dir);
        FileTreeItem rootItem = new FileTreeItem(dir);
        rootItem.setExpanded(true);
        projectTree.setRoot(rootItem);
    }

    private void refreshProjectTree() {
        File dir = projectRootDir.get();
        if (dir != null) setProjectRoot(dir);
    }

    private static class FileTreeItem extends TreeItem<File> {
        private boolean childrenLoaded = false;

        FileTreeItem(File f) { super(f); }

        @Override public boolean isLeaf() { return getValue() != null && getValue().isFile(); }

        @Override public ObservableList<TreeItem<File>> getChildren() {
            if (!childrenLoaded) {
                childrenLoaded = true;
                super.getChildren().setAll(buildChildren());
            }
            return super.getChildren();
        }

        private ObservableList<TreeItem<File>> buildChildren() {
            javafx.collections.ObservableList<TreeItem<File>> items = javafx.collections.FXCollections.observableArrayList();
            File f = getValue();
            if (f != null && f.isDirectory()) {
                File[] list = f.listFiles(path -> !path.getName().startsWith("."));
                if (list != null) {
                    java.util.Arrays.sort(list, (a,b) -> {
                        if (a.isDirectory() && !b.isDirectory()) return -1;
                        if (!a.isDirectory() && b.isDirectory()) return 1;
                        return a.getName().compareToIgnoreCase(b.getName());
                    });
                    for (File child : list) {
                        items.add(new FileTreeItem(child));
                    }
                }
            }
            return items;
        }
    }

    // ---------- Theme ----------
    private void applyTheme(MenuBar menuBar, Region statusBar) {
        boolean dark = theme.get() == Theme.DARK;
        String bg = dark ? "#1e1e1e" : "#ffffff";
        String fg = dark ? "#e0e0e0" : "#111111";
        String accent = dark ? "#2a2a2a" : "#e6e6e6";
        String editorCss = String.format("-fx-control-inner-background: %s; -fx-text-fill: %s; -fx-highlight-fill: #3574f0; -fx-highlight-text-fill: #ffffff;", bg, fg);
        terminalOutput.setStyle("-fx-font-family: 'Consolas', 'Monospaced'; -fx-font-size: 12pt; " + editorCss);
        terminalInput.setStyle(String.format("-fx-background-color: %s; -fx-text-fill: %s;", bg, fg));
        menuBar.setStyle(String.format("-fx-background-color: %s; -fx-text-fill: %s;", accent, fg));
        statusBar.setStyle(String.format("-fx-background-color: %s; -fx-border-color: %s; -fx-border-width: 1 0 0 0;", accent, dark ? "#202020" : "#c8c8c8"));
        if (projectPane != null) {
            projectPane.setStyle(String.format("-fx-background-color: %s;", dark ? "#1b1b1b" : "#f7f7f7"));
            if (projectTree != null) projectTree.setStyle(String.format("-fx-base: %s; -fx-control-inner-background: %s; -fx-text-fill: %s;", bg, bg, fg));
        }
    }
	private void showHideExplorer(BorderPane explorer, BorderPane root){
        if(root.getChildren().contains(explorer))root.getChildren().remove(explorer);
        else root.setLeft(explorer);
    }

    public static void main(String[] args) { launch(args); }
}
