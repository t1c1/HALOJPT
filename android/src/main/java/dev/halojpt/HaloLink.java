package dev.halojpt;

import android.bluetooth.*;
import android.content.Context;
import android.os.SystemClock;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.*;

final class HaloLink implements AutoCloseable {
    static final UUID SERVICE=uuid("0001"), TX=uuid("0002"), RX=uuid("0003");
    static UUID uuid(String suffix){return UUID.fromString("7a23"+suffix+"-5475-a6a4-654c-8431f6ad49c4");}
    private final Context context;
    private volatile BluetoothGatt link;
    private BluetoothGattCharacteristic tx;
    private final BlockingQueue<String> events=new LinkedBlockingQueue<>();
    private final BlockingQueue<byte[]> replies=new LinkedBlockingQueue<>();
    private volatile int mtu=23;
    private final BluetoothGattCallback cb=new BluetoothGattCallback(){
        public void onConnectionStateChange(BluetoothGatt g,int status,int state){
            if(g!=link)return;
            if(state==BluetoothProfile.STATE_CONNECTED) events.offer("connected:"+status);
            if(state==BluetoothProfile.STATE_DISCONNECTED){events.offer("disconnected:"+status);replies.offer(new byte[0]);}
        }
        public void onMtuChanged(BluetoothGatt g,int n,int s){if(g==link){mtu=n;events.offer("mtu:"+s);}}
        public void onServicesDiscovered(BluetoothGatt g,int s){if(g==link)events.offer("services:"+s);}
        public void onDescriptorWrite(BluetoothGatt g,BluetoothGattDescriptor d,int s){if(g==link)events.offer("subscribe:"+s);}
        public void onCharacteristicWrite(BluetoothGatt g,BluetoothGattCharacteristic c,int s){if(g==link)events.offer("write:"+s);}
        public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c){if(g==link)replies.offer(c.getValue().clone());}
    };
    HaloLink(Context context){this.context=context.getApplicationContext();}
    private void waitFor(String event) throws Exception {
        String value=events.poll(12,TimeUnit.SECONDS);
        if(!(event+":0").equals(value))throw new IOException("Bluetooth "+event+" failed ("+value+"). Reconnect the glasses.");
    }
    void connect(BluetoothDevice device) throws Exception {
        if(context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT)!=android.content.pm.PackageManager.PERMISSION_GRANTED)throw new IOException("Grant nearby devices permission first.");
        close(); events.clear();replies.clear();mtu=23;
        try{
            link=device.connectGatt(context,false,cb,BluetoothDevice.TRANSPORT_LE);
            waitFor("connected");
            if(!link.requestMtu(512))throw new IOException("Could not request Bluetooth packet size.");
            waitFor("mtu");
            if(mtu<205)throw new IOException("Bluetooth packet size is too small for the Halo commands.");
            if(!link.discoverServices())throw new IOException("Service discovery failed.");
            waitFor("services");
            BluetoothGattService service=link.getService(SERVICE);
            if(service==null)throw new IOException("Halo service is unavailable.");
            tx=service.getCharacteristic(TX);
            BluetoothGattCharacteristic rx=service.getCharacteristic(RX);
            if(tx==null||rx==null||!link.setCharacteristicNotification(rx,true))throw new IOException("Halo notifications unavailable.");
            BluetoothGattDescriptor desc=rx.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"));
            if(desc==null)throw new IOException("Notification descriptor is missing.");
            desc.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            if(!link.writeDescriptor(desc))throw new IOException("Notification setup failed.");
            waitFor("subscribe");write(new byte[]{3});Thread.sleep(250);lua("print(frame.FIRMWARE_VERSION)");
            try(InputStream in=context.getAssets().open("hud.json")){
                JSONArray commands=new JSONArray(new BufferedReader(new InputStreamReader(in,StandardCharsets.UTF_8)).lines().collect(java.util.stream.Collectors.joining()));
                for(int i=0;i<commands.length();i++)exec(commands.getString(i));
            }
            hud("idle");
        }catch(Exception ex){close();throw ex;}
    }
    private void write(byte[] data)throws Exception{
        if(context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT)!=android.content.pm.PackageManager.PERMISSION_GRANTED)throw new IOException("Grant nearby devices permission first.");
        BluetoothGatt g=link;
        if(g==null || tx==null)throw new IOException("Connect your glasses first.");
        if(data.length>mtu-3)throw new IOException("Command exceeds negotiated Bluetooth size.");
        tx.setValue(data);tx.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
        if(!g.writeCharacteristic(tx))throw new IOException("Glasses are busy.");
        waitFor("write");
    }
    String lua(String command)throws Exception{
        replies.clear();write(command.getBytes(StandardCharsets.UTF_8));
        long deadline=SystemClock.elapsedRealtime()+7000;
        while(SystemClock.elapsedRealtime()<deadline){
            byte[] reply=replies.poll(Math.max(1,deadline-SystemClock.elapsedRealtime()),TimeUnit.MILLISECONDS);
            if(reply==null||reply.length==0)break;
            String value=new String(reply,StandardCharsets.UTF_8).trim();
            if(!value.isEmpty())return value;
        }
        throw new IOException("No reply from Halo.");
    }
    void exec(String command)throws Exception{String result=lua(command+";print('OK')");if(!result.equals("OK"))throw new IOException(result);}
    void hud(String state)throws Exception{exec("Hj.show("+JSONObject.quote(state)+")");}
    int battery()throws Exception{return Math.round(Float.parseFloat(lua("print(frame.battery_level())")));}
    byte[] photo()throws Exception{
        hud("photo");exec("frame.camera.power_save(false)");
        try{
            Thread.sleep(1500);exec("frame.camera.capture{resolution=640,quality='HIGH'}");
            long deadline=SystemClock.elapsedRealtime()+10000;
            while(!lua("print(frame.camera.image_ready())").equals("true")){
                if(SystemClock.elapsedRealtime()>deadline)throw new IOException("Camera timed out.");Thread.sleep(100);
            }
            int n=Math.min(200,(Math.min(mtu-3,Math.round(Float.parseFloat(lua("print(frame.bluetooth.max_length())"))))-4)/2);
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            deadline=SystemClock.elapsedRealtime()+90000;
            while(SystemClock.elapsedRealtime()<deadline){
                String data=lua("local s=frame.camera.read("+n+");if s and #s>0 then print((s:gsub('.',function(c)return string.format('%02x',c:byte())end))) else print('end') end");
                if(data.equals("end")){
                    byte[] jpg=out.toByteArray();
                    if(jpg.length<4||jpg[0]!=(byte)255||jpg[1]!=(byte)216||jpg[jpg.length-2]!=(byte)255||jpg[jpg.length-1]!=(byte)217)throw new IOException("Incomplete photo.");
                    return jpg;
                }
                if(!data.matches("([0-9a-fA-F]{2})+")||out.size()>2097152)throw new IOException("Photo transfer failed.");
                for(int i=0;i<data.length();i+=2)out.write(Integer.parseInt(data.substring(i,i+2),16));
            }
            throw new IOException("Photo transfer timed out.");
        }finally{exec("frame.camera.power_save(true)");hud("idle");}
    }
    void display(String[] lines,int start)throws Exception{
        exec("frame.display.clear(0)");hud("answer");exec("frame.display.set_font(0,8,1)");
        for(int i=0;i<7&&start+i<lines.length;i++)exec("frame.display.text("+JSONObject.quote(lines[start+i])+",100,"+(68+i*8)+",0xFFFFFF)");
    }
    void play(byte[] pcm)throws Exception{
        if(context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT)!=android.content.pm.PackageManager.PERMISSION_GRANTED)throw new IOException("Grant nearby devices permission first.");
        if(tx==null||link==null)throw new IOException("Connect your glasses first.");
        BluetoothGattCharacteristic audio=link.getService(SERVICE).getCharacteristic(uuid("0005"));
        if(audio==null)throw new IOException("Halo speaker unavailable.");
        int volume=Math.round(Float.parseFloat(lua("print(frame.speaker.volume())")));
        exec("frame.speaker.start{encoder='pcm',sample_rate=16000,channels=1,volume="+volume+"}");
        try{
            int packet=Math.min(480,mtu-3)/2*2;
            long start=SystemClock.elapsedRealtime();
            audio.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
            for(int offset=0;offset<pcm.length;offset+=packet){
                long delay=start+offset/32-80-SystemClock.elapsedRealtime();
                if(delay>0)Thread.sleep(delay);
                audio.setValue(java.util.Arrays.copyOfRange(pcm,offset,Math.min(pcm.length,offset+packet)));
                if(!link.writeCharacteristic(audio))throw new IOException("Speaker connection interrupted.");
                waitFor("write");
            }
            Thread.sleep(Math.max(250,start+pcm.length/32+250-SystemClock.elapsedRealtime()));
        }finally{if(link!=null)exec("frame.speaker.stop()");}
    }
    void release()throws Exception{try{if(tx!=null){exec("frame.display.clear(0)");write(new byte[]{4});}}finally{close();}}
    @Override public void close(){BluetoothGatt old=link;link=null;tx=null;if(old!=null && context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT)==android.content.pm.PackageManager.PERMISSION_GRANTED){old.disconnect();old.close();}}
}
