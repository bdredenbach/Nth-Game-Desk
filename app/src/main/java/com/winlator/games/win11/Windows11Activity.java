package com.winlator.games.win11;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.net.*;
import android.os.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.io.*;
import java.util.concurrent.*;
import com.winlator.games.win11.WindowsVm.BootMode;

/** Full-system emulator on the dedicated Windows 11 disk. All guest files live outside Wine. */
public final class Windows11Activity extends Activity {
    private static final int MEDIA=11, GUIDED_MEDIA=12, SAVE_DIAGNOSTICS=13;
    private String exportFilename;
    private static final String DOWNLOAD="https://www.microsoft.com/software-download/windows11arm64";
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private WindowsVm vm;
    private VmScreen screen;
    private StartupTest startup;
    private GuidedInstall guide;
    private AlertDialog editionDialog;
    private Button pickEdition;
    private java.util.Map<Integer,String> choices;
    private boolean testing;
    private TextView status;
    private LinearLayout column;
    private volatile boolean closing;
    private boolean busy;

    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);vm=new WindowsVm(this); startup=new StartupTest(this, vm);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (saved!=null) exportFilename=saved.getString("windowsReport");
        menu(null);
    }
    private int dp(int n){return Math.round(getResources().getDisplayMetrics().density*n);}
    private LinearLayout layout(){
        LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.rgb(16,22,31));box.setPadding(dp(12),dp(6),dp(12),dp(6));return box;
    }
    private TextView text(LinearLayout parent,String value,int size){
        TextView t=new TextView(this);t.setText(value);t.setTextColor(Color.WHITE);t.setTextSize(size);parent.addView(t);return t;
    }
    private Button button(LinearLayout parent,String label,Runnable act){
        Button b=new Button(this);b.setText(label);b.setAllCaps(false);parent.addView(b);b.setOnClickListener(v->act.run());return b;
    }
    private void menu(String failure){
        busy=false;screen=null;
        ScrollView scroll=new ScrollView(this);column=layout();scroll.addView(column);setContentView(scroll);
        text(column,"Windows 11",24);
        text(column,"ARM64 · 4 GiB memory · dedicated expanding 80 GiB drive",15);
        if(failure!=null){TextView detail=text(column,failure,15);detail.setTextIsSelectable(true);}
        WindowsVm imageDrive=new WindowsVm(this,true);
        if (imageDrive.disk.isFile() && imageDrive.installedMarker().isFile()) {
            button(column,"Start Windows",()->boot(BootMode.IMAGE_DRIVE));
        } else {
            button(column,"Guided Windows install",()->{
                if(vm.iso.isFile()) boot(BootMode.GUIDED);
                else pick(GUIDED_MEDIA);
            });
        }
        button(column,"Windows diagnostics",this::showDiagnostics);
        button(column,"Run startup test",this::runStartupTest);
        if(startup.report.isFile())button(column,"Last startup test",this::showStartupReport);
        if(vm.iso.isFile()) {
            button(column,"Start Windows Setup",()->boot(BootMode.SETUP));
            button(column,"Start Setup with English (US)",()->boot(BootMode.SETUP_US));
            button(column,"Install Windows from image",this::showImageInstall);
        }
        if(new WindowsVm(this, true).disk.isFile())
            button(column,"Boot image-installed Windows",()->boot(BootMode.IMAGE_DRIVE));
        if(vm.disk.isFile())button(column,"Boot Windows drive",()->boot(BootMode.DRIVE));
        button(column,vm.iso.isFile()?"Choose another ARM64 ISO":"Choose ARM64 ISO",this::pick);
        button(column,"Get ISO from Microsoft",()->{
            try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(DOWNLOAD)));}
            catch(ActivityNotFoundException e){menu("Open "+DOWNLOAD+" in your browser.");}
        });
        if(!vm.iso.isFile())text(column,"Download Microsoft’s ARM64 ISO, then choose it here. Game Desk copies it to this app’s private storage.",14);
        if(vm.log.isFile())button(column,"Last boot",()->showReport("Windows 11 last boot", vm.tail()));
    }
    private void runStartupTest() {
        testing = true;
        busy = true;
        column = layout();
        setContentView(column);
        status = text(column, "Preparing startup test…", 18);
        worker.execute(() -> {
            String failure = null;
            try {
                startup.run(this::status);
            } catch (IOException e) {
                failure = message(e);
            }
            String error = failure;
            ui(() -> {
                testing = false;
                menu(error);
                if (error == null) showStartupReport();
            });
        });
    }

    private void showStartupReport() {
        String report;
        try {
            report = new String(java.nio.file.Files.readAllBytes(startup.report.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            menu(message(e));
            return;
        }
        showReport("Windows 11 startup test", report);
    }

    private void showReport(String title, String content) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(content)
                .setPositiveButton("Copy report", (dialog, which) -> {
                    getSystemService(ClipboardManager.class).setPrimaryClip(
                            ClipData.newPlainText(title, content));
                    Toast.makeText(this, "Report copied", Toast.LENGTH_SHORT).show();
                }).setNegativeButton("Close", null).show();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("windowsReport", exportFilename);
    }

    private void showExportError(Exception failure) {
        new AlertDialog.Builder(this).setTitle("Could not save Windows log").setMessage(message(failure))
                .setPositiveButton("Close",null).show();
    }

    private void showDiagnostics() {
        new Thread(() -> {
            String report = WindowsDiagnostics.report(this);
            ui(() -> new AlertDialog.Builder(this).setTitle("Windows diagnostics")
                    .setMessage("Save a text file with the available installer logs, Windows emulator output, and recent Android app exits. You can send it after Game Desk closes.")
                    .setPositiveButton("Save log file", (dialog, which) -> saveDiagnostics(report))
                    .setNeutralButton("Copy report", (dialog, which) -> {
                        getSystemService(ClipboardManager.class).setPrimaryClip(
                                ClipData.newPlainText("Windows diagnostics", report));
                        Toast.makeText(this, "Report copied", Toast.LENGTH_SHORT).show();
                    }).setNegativeButton("Close", null).show());
        }, "Read Windows diagnostics").start();
    }

    private void saveDiagnostics(String report) {
        new Thread(() -> {
            try {
                File snapshot = File.createTempFile("windows-report-", ".txt", getCacheDir());
                java.nio.file.Files.write(snapshot.toPath(), report.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                ui(() -> {
                    exportFilename = snapshot.getName();
                    String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(new java.util.Date());
                    Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/plain")
                            .addCategory(Intent.CATEGORY_OPENABLE)
                            .putExtra(Intent.EXTRA_TITLE,"Nth-Game-Desk-Windows-" + stamp + ".txt");
                    try { startActivityForResult(intent, SAVE_DIAGNOSTICS); }
                    catch (ActivityNotFoundException failure) {
                        snapshot.delete();
                        exportFilename = null;
                        showExportError(failure);
                    }
                });
            } catch (IOException failure) { ui(() -> showExportError(failure)); }
        }, "Prepare Windows log").start();
    }

    private void pick(){pick(MEDIA);}
    private void pick(int request){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
        try{startActivityForResult(i,request);}catch(ActivityNotFoundException e){menu("Android’s document picker is unavailable.");}
    }
    @Override protected void onActivityResult(int req,int result,Intent data){
        super.onActivityResult(req,result,data);
        if (req == SAVE_DIAGNOSTICS) {
            File report = exportFilename == null ? null : new File(getCacheDir(), exportFilename);
            exportFilename = null;
            if (report != null && result == RESULT_OK && data != null && data.getData() != null) {
                Uri target = data.getData();
                new Thread(() -> {
                    try (OutputStream output = getContentResolver().openOutputStream(target, "wt")) {
                        if (output == null) throw new IOException("Android could not open the selected file.");
                        java.nio.file.Files.copy(report.toPath(), output);
                    } catch (Exception failure) {
                        ui(() -> showExportError(failure));
                        return;
                    } finally { report.delete(); }
                    ui(() -> Toast.makeText(this, "Windows log saved", Toast.LENGTH_LONG).show());
                }, "Save Windows log").start();
            } else if (report != null) report.delete();
            return;
        }
        if((req!=MEDIA && req!=GUIDED_MEDIA) || result!=RESULT_OK || data==null || data.getData()==null)return;
        Uri uri=data.getData();busy=true;
        column=layout();setContentView(column);status=text(column,"Opening installation media…",18);
        worker.execute(()->{try{vm.importIso(uri,this::status);ui(()->boot(req==GUIDED_MEDIA ? BootMode.GUIDED : BootMode.SETUP));}catch(Exception e){WindowsDiagnostics.record(vm,"ISO import failed: "+message(e));ui(()->menu(message(e)));}});
    }
    private void ui(Runnable r){runOnUiThread(()->{if(!closing&&!isDestroyed())r.run();});}
    private void status(String s){ui(()->status.setText(s));}
    private String message(Exception e){return e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();}
    private void showSetupTools(Button toolsButton, WindowsVm session) {
        String[] names = {"Open command prompt", "Read Setup log", "Go to end of log"};
        new AlertDialog.Builder(this).setTitle("Windows Setup tools")
                .setItems(names, (dialog, choice) -> {
                    if (choice == 1) {
                        new AlertDialog.Builder(this).setTitle("Read Setup log")
                                .setMessage("Open the command prompt first and wait for the black window with an X: prompt. Game Desk will open the activity log in Windows Notepad.")
                                .setPositiveButton("Run at prompt", (d, which) ->
                                        runSetupTool(toolsButton, session, SetupKeys.LOG, true))
                                .setNegativeButton("Cancel", null).show();
                    } else {
                        String key = choice == 0 ? "shift-f10" : "ctrl-end";
                        runSetupTool(toolsButton, session, new String[]{key}, false);
                    }
                }).setNegativeButton("Cancel", null).show();
    }

    private void runSetupTool(Button button, WindowsVm session, String[] input, boolean commands) {
        button.setEnabled(false);
        new Thread(() -> {
            try {
                SetupKeys.send(session, input, commands);
            } catch (IOException e) {
                ui(() -> Toast.makeText(this, message(e), Toast.LENGTH_LONG).show());
            } finally {
                ui(() -> button.setEnabled(true));
            }
        }, "Windows Setup keyboard").start();
    }

    private void showImageInstall() {
        long freeGiB = getNoBackupFilesDir().getUsableSpace() / (1024L * 1024 * 1024);
        new AlertDialog.Builder(this).setTitle("Install Windows from image")
                .setMessage("Use the imported ISO and a separate expanding 80 GiB drive. Android currently has "
                        + freeGiB + " GiB free. You will choose the Windows edition and confirm before files are applied.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Start image installer", (dialog, which) -> boot(BootMode.IMAGE_INSTALL)).show();
    }

    private void showEditions() {
        GuidedInstall current=guide;
        if (current==null || choices==null || editionDialog!=null) return;
        Integer[] indices=choices.keySet().toArray(new Integer[0]);
        if(indices.length==0) return;
        String[] names=choices.values().toArray(new String[0]);
        int[] selected={0};
        long free=getNoBackupFilesDir().getUsableSpace()/(1024L*1024*1024);
        LinearLayout header=layout();
        text(header,"Install Windows",22);
        text(header,"Choose the edition for your license. Game Desk will install it from your ISO onto its Windows drive and start it automatically. Your phone has "+free+" GiB free.",15);
        AlertDialog dialog=new AlertDialog.Builder(this).setCustomTitle(header)
                .setSingleChoiceItems(names,0,(d,i)->selected[0]=i)
                .setNegativeButton("Back",null)
                .setPositiveButton("Install",(d,w)->{
                    pickEdition.setEnabled(false);
                    status("Checking the selected edition…");
                    int index=indices[selected[0]];
                    new Thread(()->{
                        try {current.select(index);}
                        catch(IOException failure){ui(()->{if(guide==current){status(message(failure));pickEdition.setEnabled(true);}});}
                    },"Windows edition selection").start();
                }).create();
        editionDialog=dialog;
        dialog.setOnDismissListener(d->{if(editionDialog==dialog)editionDialog=null;});
        dialog.show();
    }

    private void boot(BootMode mode){
        boolean guided = mode == BootMode.GUIDED;
        boolean imageInstall = mode == BootMode.IMAGE_INSTALL;
        boolean setup = mode != BootMode.DRIVE && mode != BootMode.IMAGE_DRIVE;
        if (imageInstall || guided || mode == BootMode.IMAGE_DRIVE) vm = new WindowsVm(this, true);
        busy=true;column=layout();setContentView(column);status=text(column,"Starting Windows 11…",14);
        VmScreen display=new VmScreen(this);screen=display;column.addView(display,new LinearLayout.LayoutParams(-1,0,1));
        HorizontalScrollView keyBar=new HorizontalScrollView(this);column.addView(keyBar);
        LinearLayout keys=new LinearLayout(this);keyBar.addView(keys);
        if (guided) {
            display.setEnabled(false);
            choices=null;
            pickEdition=button(keys,"Choose edition",this::showEditions);
            pickEdition.setVisibility(View.GONE);
            guide=new GuidedInstall(vm,display,new GuidedInstall.Listener(){
                public void status(String msg){ui(()->{
                    if(guide==null)return;
                    Windows11Activity.this.status.setText(msg);
                    pickEdition.setVisibility(View.GONE);
                    if(editionDialog!=null)editionDialog.dismiss();
                });}
                public void editions(java.util.Map<Integer,String> available){ui(()->{
                    if(guide==null)return;
                    choices=available;
                    Windows11Activity.this.status.setText("Choose the edition of Windows to install.");
                    pickEdition.setVisibility(View.VISIBLE);
                    showEditions();
                });}
            });
        } else {
            button(keys,"Space",()->display.stroke(32));button(keys,"Enter",()->display.stroke(0xff0d));
            button(keys,"Keyboard",()->{display.requestFocus();getSystemService(InputMethodManager.class).showSoftInput(display,InputMethodManager.SHOW_IMPLICIT);});
        }
        if (imageInstall) {
            WindowsVm imageSession = vm;
            Button installer = new Button(this);
            installer.setText("Image installer"); installer.setAllCaps(false); keys.addView(installer);
            installer.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Windows image installer")
                    .setItems(new String[]{"Open command prompt", "Run installer at prompt", "Confirm selected edition"},
                            (dialog, choice) -> {
                                if (choice == 2) {
                                    new AlertDialog.Builder(this).setTitle("Install the selected Windows edition?")
                                            .setMessage("Continue when the Windows prompt asks you to type INSTALL. Files will be written to the separate image-install drive.")
                                            .setNegativeButton("Cancel", null)
                                            .setPositiveButton("Install", (d, w) ->
                                                    runSetupTool(installer, imageSession, new String[]{"install"}, true)).show();
                                } else {
                                    runSetupTool(installer, imageSession, choice == 0 ? new String[]{"shift-f10"}
                                            : SetupKeys.IMAGE_INSTALL, choice == 1);
                                }
                            })
                    .setNegativeButton("Close", null).show());
        }
        if (!guided && (setup || mode == BootMode.IMAGE_DRIVE)) {
            Button toolsButton = new Button(this);
            toolsButton.setText("Setup tools"); toolsButton.setAllCaps(false); keys.addView(toolsButton);
            WindowsVm activeSession = vm;
            toolsButton.setOnClickListener(v -> showSetupTools(toolsButton, activeSession));
            Button network = new Button(this);
            network.setText("Network"); network.setAllCaps(false); keys.addView(network);
            network.setOnClickListener(v -> {
                network.setEnabled(false);
                WindowsVm active = vm;
                new Thread(() -> {
                    try {
                        active.connectNetwork();
                        ui(() -> status.setText("Windows network adapter connected."));
                    } catch (IOException e) {
                        ui(() -> { status.setText(message(e)); network.setEnabled(true); });
                    }
                }, "Windows network").start();
            });
        }
        button(keys,"Windows diagnostics",this::showDiagnostics);
        button(keys,"Close",this::onBackPressed);
        display.requestFocus();
        WindowsVm session=vm;
        GuidedInstall guidedSession=guide;
        worker.execute(()->{
            String result;
            boolean startInstalled=false;
            boolean displayOpened=false;
            try{
                session.start(mode,this::status);
                LocalSocket connection=null;
                for(int i=0;i<300 && session.running() && !closing;i++){
                    try{connection=session.socket("screen.sock");break;}catch(IOException pending){SystemClock.sleep(100);}
                }
                if(connection==null)throw new IOException("Windows display did not open.");
                displayOpened=true;
                display.display(connection,()->{
                    if(guided){status("Opening the Windows installer. This can take several minutes…");guidedSession.start();}
                    else if (imageInstall) status("When Windows Setup appears, tap Image installer and open the command prompt.");
                    else if (mode == BootMode.IMAGE_DRIVE) status("Windows image drive · offline");
                    else if (mode == BootMode.SETUP_US) status("Windows Setup · English (US) · offline");
                    else status(setup?"Windows Setup · offline · tap Network when you need a connection":"Windows 11");
                    if(setup) session.bootFromSelectedMedia(display);
                });
                result="Windows session ended.";
            }catch(Exception e){
                result = (message(e) + " " + session.exitDetail()).trim();
                if (session.log.isFile()) {
                    try {
                        java.nio.file.Files.write(session.log.toPath(),
                                ("\n" + result + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8),
                                java.nio.file.StandardOpenOption.APPEND);
                    } catch (IOException ignored) { /* The error is also shown on the shelf. */ }
                }
            }
            finally{
                if(guidedSession!=null)guidedSession.close();
                if(guided && displayOpened && !closing) {
                    try {
                        String phase=GuidedInstall.stage(GuidedInstall.readLog(session.guideDisk()));
                        if ((guidedSession.ready || phase.equals("@READY")) && session.awaitGuestShutdown()) {
                            java.nio.file.Files.write(session.installedMarker().toPath(),new byte[]{1});
                            startInstalled=true;
                        }
                    } catch(IOException ignored) { /* Keep the disk available for a manual boot. */ }
                    catch(InterruptedException ended) {Thread.currentThread().interrupt();}
                }
                session.stop();
            }
            if(startInstalled){
                ui(()->{guide=null;if(editionDialog!=null)editionDialog.dismiss();boot(BootMode.IMAGE_DRIVE);});
                return;
            }
            WindowsDiagnostics.record(session, result);
            String report=session.tail();
            String ending = report.endsWith(result) ? report : result + (report.isEmpty() ? "" : "\n" + report);
            ui(()->{guide=null;if(editionDialog!=null)editionDialog.dismiss();vm=new WindowsVm(this);menu(ending);});
        });
    }
    @Override public void onBackPressed(){
        if(testing || !busy){super.onBackPressed();return;}
        new AlertDialog.Builder(this).setTitle("Close Windows 11?")
                .setMessage("This powers off the virtual machine. For a normal shutdown, use Shut down inside Windows.")
                .setNegativeButton("Keep open",null).setPositiveButton("Close", (d,w)->finish()).show();
    }
    @Override protected void onDestroy(){
        closing=true;if(guide!=null)guide.close();if(editionDialog!=null)editionDialog.dismiss();if(screen!=null)screen.disconnect();
        WindowsVm session=vm;new Thread(session::stop,"Windows VM stop").start();
        worker.shutdownNow();super.onDestroy();
    }
}
