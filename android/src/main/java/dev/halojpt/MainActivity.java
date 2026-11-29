package dev.halojpt;

import android.Manifest;
import android.app.*;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.*;
import android.speech.RecognizerIntent;
import android.view.View;
import android.widget.*;
import androidx.core.content.FileProvider;
import java.io.*;
import java.text.Normalizer;
import java.util.*;
import java.util.concurrent.*;

public class MainActivity extends Activity {
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Map<String,BluetoothDevice> nearby=new LinkedHashMap<>();
    private HaloSpeech speech; private CheckBox clarity; private HaloLink halo; private BluetoothAdapter adapter;
    private LinearLayout layout; private EditText prompt; private TextView status;
    private ImageView preview; private File picture; private boolean busy,connected,scanning; private int line;
    private ScanCallback callback;
    private interface Work{void run()throws Exception;}
    private void text(String value){runOnUiThread(()->status.setText(value));}
    private void work(Work job){
        if(busy){text("Wait for the current glasses operation.");return;}busy=true;
        worker.execute(()->{try{job.run();}catch(Exception e){text(e.getMessage()==null?"Operation failed. Reconnect Halo.":e.getMessage());}
        finally{runOnUiThread(()->busy=false);}});
    }
    private void button(String name,View.OnClickListener action){Button b=new Button(this);b.setText(name);b.setAllCaps(false);b.setOnClickListener(action);layout.addView(b);}
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);halo=new HaloLink(this);speech=new HaloSpeech(this);adapter=getSystemService(BluetoothManager.class).getAdapter();
        ScrollView scroll=new ScrollView(this);layout=new LinearLayout(this);layout.setOrientation(LinearLayout.VERTICAL);int pad=(int)(20*getResources().getDisplayMetrics().density);
        layout.setPadding(pad,pad+getResources().getDisplayMetrics().densityDpi/6,pad,pad+40);scroll.addView(layout);setContentView(scroll);
        TextView title=new TextView(this);title.setText("HALOJPT");title.setTextSize(34);layout.addView(title);
        status=new TextView(this);layout.addView(status);text("Release Halo from Noa or the Mac, then find your glasses.");
        button("Find and connect Halo",v->find());
        button("Take a Halo photo",v->work(()->{text("Taking a photo…");byte[] jpg=halo.photo();
            File dir=new File(getCacheDir(),"shared");if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("Photo cache unavailable.");
            File f=File.createTempFile("halo-",".jpg",dir);try(FileOutputStream out=new FileOutputStream(f)){out.write(jpg);}
            runOnUiThread(()->{picture=f;preview.setImageBitmap(BitmapFactory.decodeByteArray(jpg,0,jpg.length));text("Photo ready.");});}));
        preview=new ImageView(this);preview.setAdjustViewBounds(true);preview.setMaxHeight(pad*14);layout.addView(preview);
        button("Remove photo",v->{picture=null;preview.setImageDrawable(null);});
        prompt=new EditText(this);prompt.setHint("Ask about your photo or paste an answer");prompt.setMinLines(2);layout.addView(prompt);
        button("Dictate with phone microphone",v->{Intent i=new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            if(i.resolveActivity(getPackageManager())==null){text("Speech input unavailable. Use keyboard dictation.");return;}
            if(connected)work(()->halo.hud("listen"));startActivityForResult(i,2);});
        button("Open in ChatGPT",v->share(prompt.getText().toString()));
        button("Translate photo into English",v->share("Transcribe the visible text and translate it into English."));
        button("Describe photo",v->share("Describe this photo. Mention anything unclear."));
        button("Read text on lens",v->{line=0;showPage();});
        button("Previous page",v->{line=Math.max(0,line-7);showPage();});
        button("Next page",v->{line+=7;showPage();});
        button("Glasses battery",v->work(()->{halo.hud("idle");text("Halo battery: "+halo.battery()+"%");}));
        clarity=new CheckBox(this);clarity.setText("Speech clarity");clarity.setChecked(true);layout.addView(clarity);
        button("Play speaker sample",v->speak("Halo speaker check. The next train leaves from platform three."));
        button("Speak text on Halo",v->speak(prompt.getText().toString()));
        button("Disconnect",v->work(()->{halo.release();connected=false;text("Disconnected.");}));
        if(saved!=null){prompt.setText(saved.getString("prompt",""));String name=saved.getString("photo");if(name!=null){File f=new File(new File(getCacheDir(),"shared"),new File(name).getName());if(f.isFile()){picture=f;preview.setImageBitmap(BitmapFactory.decodeFile(f.toString()));}}}
        else incoming(getIntent());
        File[] cached=new File(getCacheDir(),"shared").listFiles();
        if(cached!=null)for(File f:cached)if(f.lastModified()<System.currentTimeMillis()-86400000L)f.delete();
    }
    private void speak(String value){
        if(!connected){text("Connect your glasses first.");return;}
        boolean filter=clarity.isChecked();
        work(()->{text("Preparing speech…");byte[] pcm=speech.render(value,filter);text("Playing on Halo…");halo.play(pcm);text("Playback finished.");});
    }
    private void incoming(Intent i){if(Intent.ACTION_SEND.equals(i.getAction())&&"text/plain".equals(i.getType())){prompt.setText(i.getCharSequenceExtra(Intent.EXTRA_TEXT));line=0;}}
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putString("prompt",prompt.getText().toString());if(picture!=null)b.putString("photo",picture.getName());}
    private void showPage(){
        String s=Normalizer.normalize(prompt.getText(),Normalizer.Form.NFKD).replaceAll("\\p{M}","").replaceAll("[^\\x20-\\x7E\\s]","?").trim();
        if(s.isEmpty()){text("Enter or share some text first.");return;}
        ArrayList<String> rows=new ArrayList<>();String row="";
        for(String w:s.split("\\s+")){
            if(!row.isEmpty()&&row.length()+1+w.length()>8){rows.add(row);row="";}
            while(w.length()>8){rows.add(w.substring(0,8));w=w.substring(8);}
            row+=(row.isEmpty()?"":" ")+w;
        }
        if(!row.isEmpty())rows.add(row);line=Math.min(line,((rows.size()-1)/7)*7);int start=line;
        work(()->{halo.display(rows.toArray(new String[0]),start);text("Lens page "+(start/7+1)+" of "+((rows.size()+6)/7));});
    }
    private void share(String value){
        if(busy){text("Wait for the glasses to finish.");return;}
        if(value.trim().isEmpty()&&picture==null){text("Enter a question or take a photo first.");return;}
        if(picture==null&&(value.startsWith("Transcribe the visible")||value.startsWith("Describe this photo"))){text("Take a photo first.");return;}
        Intent i=new Intent(Intent.ACTION_SEND);i.setPackage("com.openai.chatgpt");i.setType(picture==null?"text/plain":"image/jpeg");
        i.putExtra(Intent.EXTRA_TEXT,value.trim().isEmpty()?"Describe this photo.":value);
        if(picture!=null){Uri u=FileProvider.getUriForFile(this,getPackageName()+".photos",picture);i.putExtra(Intent.EXTRA_STREAM,u);
            i.setClipData(ClipData.newRawUri("Halo photo",u));i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);}
        try{startActivity(i);text("Review and send in ChatGPT. Share answer text back to HALOJPT to read it on the lens.");}
        catch(ActivityNotFoundException e){i.setPackage(null);startActivity(Intent.createChooser(i,"Share with an installed app"));}
    }
    private void find(){
        if(busy||scanning)return;
        if(checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)!=PackageManager.PERMISSION_GRANTED||checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT},1);return;}
        if(adapter==null||!adapter.isEnabled()){text("Enable Bluetooth on this phone.");return;}
        nearby.clear();for(BluetoothDevice d:adapter.getBondedDevices())if(d.getName()!=null&&d.getName().toLowerCase(Locale.ROOT).startsWith("halo"))nearby.put(d.getAddress(),d);
        callback=new ScanCallback(){
            @Override public void onScanResult(int t,ScanResult r){if(checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED)return;BluetoothDevice d=r.getDevice();String n=d.getName();
                if(scanning&&n!=null&&n.toLowerCase(Locale.ROOT).startsWith("halo"))nearby.put(d.getAddress(),d);}
            @Override public void onScanFailed(int code){scanning=false;text("Bluetooth scan failed ("+code+"). Try again.");}
        };scanning=true;text("Looking for Halo…");adapter.getBluetoothLeScanner().startScan(callback);ui.postDelayed(this::choose,6000);
    }
    private void choose(){
        if(!scanning||isFinishing()||isDestroyed())return;stopScan();BluetoothDevice[] devices=nearby.values().toArray(new BluetoothDevice[0]);
        if(devices.length==0){text("Wake your glasses and release their other Bluetooth connection.");return;}
        if(checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED)return;
        String[] names=new String[devices.length];for(int j=0;j<names.length;j++)names[j]=devices[j].getName()+" · "+devices[j].getAddress();
        new AlertDialog.Builder(this).setTitle("Choose your Halo").setItems(names,(dlg,j)->work(()->{connected=false;halo.connect(devices[j]);connected=true;text("Connected · "+halo.battery()+"% battery");})).show();
    }
    private void stopScan(){if(scanning){scanning=false;if(checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)==PackageManager.PERMISSION_GRANTED && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED && adapter.isEnabled())adapter.getBluetoothLeScanner().stopScan(callback);}}
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){super.onRequestPermissionsResult(r,p,g);if(r==1&&g.length==2&&g[0]==0&&g[1]==0)find();else text("Nearby devices permission is required for glasses controls.");}
    @Override protected void onActivityResult(int req,int res,Intent data){super.onActivityResult(req,res,data);if(req==2){if(connected)work(()->halo.hud("idle"));if(res==RESULT_OK&&data!=null){ArrayList<String> t=data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);if(t!=null&&!t.isEmpty())prompt.setText(t.get(0));}}}
    @Override protected void onDestroy(){stopScan();ui.removeCallbacksAndMessages(null);worker.shutdownNow();halo.close();speech.close();super.onDestroy();}
}
