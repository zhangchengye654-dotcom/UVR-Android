package app.uvr.mobile;

import android.media.*;
import android.os.SystemClock;
import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;

/** Audio processing is done in PCM16 stereo 44.1 kHz. Encode only finished stems. */
final class Exporter {
    interface Progress {void update(long pos,long total)throws IOException;}
    static final int RATE=44100;
    static void copy(File src,FileDescriptor dest,Progress cb)throws IOException {
        try(FileInputStream in=new FileInputStream(src);FileOutputStream out=new FileOutputStream(dest)){
            byte[] block=new byte[262144];int n;long pos=0;
            while((n=in.read(block))!=-1){
                out.write(block,0,n);cb.update(pos+=n,src.length());
            }
        }
    }
    static void normalize(File wav,Progress cb)throws IOException{
        try(RandomAccessFile f=new RandomAccessFile(wav,"rw")){
            byte[] buf=new byte[262144];
            ShortBuffer samples=ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
            int peak=0;
            for(int pass=0;pass<2;pass++){
                f.seek(44);
                while(f.getFilePointer()<f.length()){
                    int size=(int)Math.min(buf.length,f.length()-f.getFilePointer());
                    f.readFully(buf,0,size);
                    if(pass==0){
                        for(int i=0;i<size/2;i++)peak=Math.max(peak,Math.abs((int)samples.get(i)));
                    }else{
                        float gain=Math.min(4f,29204.f/peak);
                        for(int i=0;i<size/2;i++)samples.put(i,(short)Math.round(samples.get(i)*gain));
                        f.seek(f.getFilePointer()-size);f.write(buf,0,size);
                    }
                    cb.update(f.getFilePointer()+pass*f.length(),2*f.length());
                }
                if(peak==0)break;
            }
        }
    }
    static native boolean mp3(int input,int output,long frames,int bitrate,Progress p)throws IOException;
    static void encode(File wav,FileDescriptor fd,Options opts,Progress cb)throws IOException{
        if(opts.codec==3){
            try(android.os.ParcelFileDescriptor in=android.os.ParcelFileDescriptor.open(wav,android.os.ParcelFileDescriptor.MODE_READ_ONLY);
                android.os.ParcelFileDescriptor out=android.os.ParcelFileDescriptor.dup(fd)){
                if(!mp3(in.getFd(),out.getFd(),(wav.length()-44)/4,opts.kbps,cb))
                    throw new IOException("MP3 编码失败，请尝试 M4A");
            }
            return;
        }
        boolean flac=opts.codec==2;
        String mime=flac?MediaFormat.MIMETYPE_AUDIO_FLAC:MediaFormat.MIMETYPE_AUDIO_AAC;
        MediaFormat format=MediaFormat.createAudioFormat(mime,RATE,2);
        if(flac)format.setInteger(MediaFormat.KEY_FLAC_COMPRESSION_LEVEL,5);
        else {
            format.setInteger(MediaFormat.KEY_AAC_PROFILE,MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            format.setInteger(MediaFormat.KEY_BIT_RATE,opts.kbps*1000);
        }
        MediaCodec codec=null; MediaMuxer mux=null;
        long frames=(wav.length()-44)/4;
        try(FileInputStream src=new FileInputStream(wav);
            FileOutputStream raw=flac?new FileOutputStream(fd):null){
            FileChannel input=src.getChannel();input.position(44);
            if(!flac)mux=new MediaMuxer(fd,MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            codec=MediaCodec.createEncoderByType(mime);
            codec.configure(format,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            boolean sent=false,eos=false,header=false;
            int track=-1,packets=0;long fed=0,last=SystemClock.elapsedRealtime();
            MediaCodec.BufferInfo bi=new MediaCodec.BufferInfo();
            while(!eos){
                if(SystemClock.elapsedRealtime()-last>30000)throw new IOException("转码超时，请尝试其他格式");
                boolean moved=false;
                for(int i=0;i<8&&!sent;i++){
                    int ix=codec.dequeueInputBuffer(0);if(ix<0)break;
                    ByteBuffer b=codec.getInputBuffer(ix);b.clear();
                    int count=(int)Math.min((frames-fed)*4,b.capacity()/4*4);
                    if(b.capacity()<4)throw new IOException("编码缓存过小");
                    b.limit(count);
                    while(b.hasRemaining())if(input.read(b)<0)throw new EOFException();
                    sent=count==0;
                    codec.queueInputBuffer(ix,0,count,fed*1000000/RATE,sent?MediaCodec.BUFFER_FLAG_END_OF_STREAM:0);
                    fed+=count/4;moved=true;
                }
                int ix=codec.dequeueOutputBuffer(bi,moved?0:4000);
                if(ix==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED&&!flac){
                    track=mux.addTrack(codec.getOutputFormat());mux.start();
                }else if(ix>=0){
                    try{
                        if(bi.size>0){
                            boolean config=(bi.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)!=0;
                            ByteBuffer buf=codec.getOutputBuffer(ix);
                            buf.position(bi.offset).limit(bi.offset+bi.size);
                            if(flac){
                                if(!header){
                                    ByteBuffer data=config?buf:codec.getOutputFormat().getByteBuffer("csd-0");
                                    if(data==null)throw new IOException("系统未返回 FLAC 文件头");
                                    byte[] bytes=new byte[data.remaining()];data.get(bytes);
                                    if(bytes.length<42 || bytes[0]!='f'||bytes[1]!='L'||bytes[2]!='a'||bytes[3]!='C')
                                        throw new IOException("设备的 FLAC 编码器不兼容");
                                    for(int k=0;k<4;k++)bytes[25-k]=(byte)(frames>>(8*k));
                                    bytes[21]=(byte)((bytes[21]&0xf0)|(frames>>>32));
                                    raw.write(bytes);header=true;
                                }
                                if(!config)while(buf.hasRemaining())raw.getChannel().write(buf);
                            } else if(!config) {
                                if(track<0)throw new IOException("无法创建 M4A 音轨");
                                mux.writeSampleData(track,buf,bi);
                            }
                            if(!config)packets++;
                        }
                        eos=(bi.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;
                    }finally{codec.releaseOutputBuffer(ix,false);}
                    moved=true;
                }
                if(moved)last=SystemClock.elapsedRealtime();
                cb.update(fed,frames);
            }
            if(packets==0)throw new IOException("未获得有效的转码数据");
            if(mux!=null)mux.stop();
        }catch(MediaCodec.CodecException|IllegalArgumentException e){
            throw new IOException("系统编码器不可用，请尝试其他格式",e);
        }finally{
            if(codec!=null)codec.release();
            if(mux!=null)mux.release();
        }
    }

    // Combine one or more aligned, decoded stereo tracks without rereading a mix.
    static void mix(File[] sources,int[] gain,File dest,Progress cb)throws IOException {
        mix(sources,gain,dest,cb,false);
    }
    static void mix(File[] sources,int[] gain,File dest,Progress cb,boolean wav)throws IOException {
        FileInputStream[] input=new FileInputStream[sources.length];
        long bytes=Long.MAX_VALUE;
        try(FileOutputStream out=new FileOutputStream(dest)){
            for(int i=0;i<sources.length;++i){
                input[i]=new FileInputStream(sources[i]);
                if(wav)input[i].getChannel().position(44);
                bytes=Math.min(bytes,sources[i].length()-(wav?44:0));
            }
            ByteBuffer h=ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
            h.putInt(0x46464952).putInt((int)bytes+36).putInt(0x45564157).putInt(0x20746d66).putInt(16)
                .putInt(0x20001).putInt(RATE).putInt(RATE*4).putInt(0x100004).putInt(0x61746164).putInt((int)bytes);
            out.write(h.array());
            int[] sum=new int[65536];
            ByteBuffer buf=ByteBuffer.allocate(sum.length*2).order(ByteOrder.LITTLE_ENDIAN);
            for(long pos=0;pos<bytes;){
                int size=(int)Math.min(bytes-pos,buf.capacity());
                java.util.Arrays.fill(sum,0);
                for(int n=0;n<input.length;n++){
                    buf.clear();buf.limit(size);
                    while(buf.hasRemaining())if(input[n].getChannel().read(buf)<0)throw new EOFException();
                    for(int i=0;i<size/2;i++)sum[i]+=buf.getShort(i*2)*gain[n];
                }
                for(int i=0;i<size/2;i++)buf.putShort(i*2,(short)Math.max(-32768,Math.min(32767,Math.round(sum[i]*.01f))));
                out.write(buf.array(),0,size);cb.update(pos+=size,bytes);
            }
        }finally{for(FileInputStream file:input)if(file!=null)file.close();}
    }
}
