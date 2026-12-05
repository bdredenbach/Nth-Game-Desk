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

/** Full-system emulator on the dedicated Windows 11 disk. All guest files live outside Wine. */
public final class Windows11Activity extends Activity {
    private static final int MEDIA=11;
    private static final String DOWNLOAD="https://www.microsoft.com/software-download/windows11arm64";
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private WindowsVm vm;
    private VmScreen screen;
    private StartupTest startup;
    private boolean testing;
    private TextView status;
    private LinearLayout column;
    private volatile boolean closing;
    private boolean busy;

    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);vm=new WindowsVm(this); startup=new StartupTest(this, vm);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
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
        button(column,"Run startup test",this::runStartupTest);
        if(startup.report.isFile())button(column,"Last startup test",this::showStartupReport);
        if(vm.iso.isFile())button(column,"Start Windows Setup",()->boot(true));
        if(vm.disk.isFile())button(column,"Boot Windows drive",()->boot(false));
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

    private void pick(){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
        try{startActivityForResult(i,MEDIA);}catch(ActivityNotFoundException e){menu("Android’s document picker is unavailable.");}
    }
    @Override protected void onActivityResult(int req,int result,Intent data){
        super.onActivityResult(req,result,data);
        if(req!=MEDIA || result!=RESULT_OK || data==null || data.getData()==null)return;
        Uri uri=data.getData();busy=true;
        column=layout();setContentView(column);status=text(column,"Opening installation media…",18);
        worker.execute(()->{try{vm.importIso(uri,this::status);ui(()->boot(true));}catch(Exception e){ui(()->menu(message(e)));}});
    }
    private void ui(Runnable r){runOnUiThread(()->{if(!closing&&!isDestroyed())r.run();});}
    private void status(String s){ui(()->status.setText(s));}
    private String message(Exception e){return e.getMessage()==null?e.getClass().getSimpleName():e.getMessage();}
    private void showSetupTools(Button toolsButton, WindowsVm session) {
        String[] names = {"Open command prompt", "Start classic Setup", "Read Setup log", "Go to end of log"};
        new AlertDialog.Builder(this).setTitle("Windows Setup tools")
                .setItems(names, (dialog, choice) -> {
                    String[] keys;
                    switch (choice) {
                        case 0: keys = new String[]{"shift-f10"}; break;
                        case 3: keys = new String[]{"ctrl-end"}; break;
                        default:
                            boolean classic = choice == 1;
                            new AlertDialog.Builder(this).setTitle(names[choice])
                                    .setMessage(classic
                                        ? "Use this on the blank first Setup page. Open the command prompt first and wait for the black window with an X: prompt."
                                        : "Open the command prompt first and wait for the black window with an X: prompt. This opens a Windows Setup activity log in Notepad when available.")
                                    .setPositiveButton("Run at prompt", (d, which) -> runSetupTool(
                                            toolsButton, session, classic ? SetupKeys.CLASSIC : SetupKeys.LOG, true))
                                    .setNegativeButton("Cancel", null).show();
                            return;
                    }
                    runSetupTool(toolsButton, session, keys, false);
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

    private void boot(boolean setup){
        busy=true;column=layout();setContentView(column);status=text(column,"Starting Windows 11…",14);
        VmScreen display=new VmScreen(this);screen=display;column.addView(display,new LinearLayout.LayoutParams(-1,0,1));
        HorizontalScrollView keyBar=new HorizontalScrollView(this);column.addView(keyBar);
        LinearLayout keys=new LinearLayout(this);keyBar.addView(keys);
        button(keys,"Space",()->display.stroke(32));button(keys,"Enter",()->display.stroke(0xff0d));
        button(keys,"Keyboard",()->{display.requestFocus();getSystemService(InputMethodManager.class).showSoftInput(display,InputMethodManager.SHOW_IMPLICIT);});
        if (setup) {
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
        button(keys,"Close",this::onBackPressed);
        display.requestFocus();
        WindowsVm session=vm;
        worker.execute(()->{
            String result;
            try{
                session.start(setup,this::status);
                LocalSocket connection=null;
                for(int i=0;i<300 && session.running() && !closing;i++){
                    try{connection=session.socket("screen.sock");break;}catch(IOException pending){SystemClock.sleep(100);}
                }
                if(connection==null)throw new IOException("Windows display did not open.");
                display.display(connection,()->{
                    status(setup?"Windows Setup · offline · tap Network when you need a connection":"Windows 11");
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
            finally{session.stop();}
            String report=session.tail();
            String ending = report.endsWith(result) ? report : result + (report.isEmpty() ? "" : "\n" + report);
            ui(()->{vm=new WindowsVm(this);menu(ending);});
        });
    }
    @Override public void onBackPressed(){
        if(testing || !busy){super.onBackPressed();return;}
        new AlertDialog.Builder(this).setTitle("Close Windows 11?")
                .setMessage("This powers off the virtual machine. For a normal shutdown, use Shut down inside Windows.")
                .setNegativeButton("Keep open",null).setPositiveButton("Close", (d,w)->finish()).show();
    }
    @Override protected void onDestroy(){
        closing=true;if(screen!=null)screen.disconnect();
        WindowsVm session=vm;new Thread(session::stop,"Windows VM stop").start();
        worker.shutdownNow();super.onDestroy();
    }
}
