package dev.halojpt;

import android.content.Context;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import java.io.*;
import java.nio.*;
import java.util.UUID;
import java.util.concurrent.*;

/** Render with the phone's selected voice, then prepare mono PCM for Halo. */
final class HaloSpeech implements AutoCloseable {
    private final TextToSpeech engine;
    private final CompletableFuture<Integer> ready = new CompletableFuture<>();
    private final File cache;
    HaloSpeech(Context context) {
        cache = context.getCacheDir();
        engine = new TextToSpeech(context, ready::complete);
    }
    byte[] render(String text, boolean clarity) throws Exception {
        if (text.trim().isEmpty() || text.length() > 1600)
            throw new IOException("Choose between 1 and 1600 characters.");
        if (ready.get(10, TimeUnit.SECONDS) != TextToSpeech.SUCCESS)
            throw new IOException("Phone speech synthesis unavailable.");
        String id = UUID.randomUUID().toString();
        CompletableFuture<Boolean> done = new CompletableFuture<>();
        engine.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            public void onStart(String token) { }
            public void onDone(String token) { if (id.equals(token)) done.complete(true); }
            public void onError(String token) { if (id.equals(token)) done.complete(false); }
        });
        File file = File.createTempFile("speech", ".wav", cache);
        try {
            if (engine.synthesizeToFile(text, null, file, id) != TextToSpeech.SUCCESS ||
                    !done.get(90, TimeUnit.SECONDS)) throw new IOException("Speech synthesis failed.");
            try (RandomAccessFile input = new RandomAccessFile(file,"r")) {
                if (input.length() > 32000000) throw new IOException("Speech is too long.");
                byte[] wav = new byte[(int)input.length()];
                input.readFully(wav);
                return convert(wav, clarity);
            }
        } finally { engine.stop();file.delete(); }
    }
    static byte[] convert(byte[] wav, boolean clarity) throws IOException {
        ByteBuffer b=ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        int rate=0, channels=0;
        for(int i=12;i<=wav.length-8;){
            int type=b.getInt(i),size=b.getInt(i+4),p=i+8;
            if(size<0||size>wav.length-p) break;
            if(type==0x20746d66 && size>=16 && b.getShort(p)==1 && b.getShort(p+14)==16){
                rate=b.getInt(p+4); channels=b.getShort(p+2);
            }
            if(type==0x61746164 && rate>=8000 && rate<=96000 && channels>=1 && channels<=2){
                int frames=size/(2*channels), count=(int)((long)frames*16000/rate);
                float[] samples=new float[count];
                double decay=Math.exp(-2*Math.PI*120/16000),previous=0,output=0,peak=0;
                for(int j=0;j<count;j++){
                    double position=(double)j*rate/16000;
                    int index=(int)position,next=Math.min(frames-1,index+1);
                    double value=0;
                    for(int c=0;c<channels;c++){
                        int a=b.getShort(p+(index*channels+c)*2),z=b.getShort(p+(next*channels+c)*2);
                        value+=(a+(z-a)*(position-index))/channels;
                    }
                    output=clarity?decay*(output+value-previous):value;
                    previous=value;samples[j]=(float)output;peak=Math.max(peak,Math.abs(output));
                }
                double scale=clarity?Math.min(1,23170/Math.max(1,peak)):1;
                ByteBuffer out=ByteBuffer.allocate(count*2).order(ByteOrder.LITTLE_ENDIAN);
                for(float sample:samples)out.putShort((short)Math.round(sample*scale));
                return out.array();
            }
            i=p+size+(size&1);
        }
        throw new IOException("Phone voice must produce 16-bit PCM WAV audio.");
    }
    public void close(){engine.shutdown();}
}
