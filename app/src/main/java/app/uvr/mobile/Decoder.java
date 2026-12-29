package app.uvr.mobile;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;

/** Decode the first audio track to interleaved little-endian signed PCM16. */
final class Decoder {
    private static native boolean fastMp3(int fd,long offset,long size,int out,int sampleRate,
            int channels,long durationUs,int start,int length,Progress progress) throws IOException;
    interface Progress {
        void decoded(long positionUs, long durationUs) throws IOException;
    }

    static final class Info {
        int rate, channels;
        long duration;
        Info(int rate,int channels){this.rate=rate;this.channels=channels;}
        Info(MediaFormat format) {
            rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE, 0);
            channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT, 0);
            duration = format.getLong(MediaFormat.KEY_DURATION, 0);
        }
    }

    private static MediaFormat select(MediaExtractor ex, Context ctx, Uri uri) throws IOException {
        ex.setDataSource(ctx, uri, null);
        for (int i=0; i<ex.getTrackCount(); i++) {
            MediaFormat f=ex.getTrackFormat(i);
            String mime=f.getString(MediaFormat.KEY_MIME);
            if (mime!=null && mime.startsWith("audio/")) {
                ex.selectTrack(i);
                return f;
            }
        }
        throw new IOException("没有可读取的音轨，请选择其他音频");
    }

    static Info inspect(Context ctx, Uri uri) throws IOException {
        MediaExtractor ex=new MediaExtractor();
        try { return new Info(select(ex,ctx,uri)); }
        finally { ex.release(); }
    }

    static Info decode(Context ctx, Uri uri, File output, Progress progress) throws IOException {
        return decode(ctx,uri,output,progress,0,0);
    }

    static Info decode(Context ctx, Uri uri, File output,Progress progress,int start,int length)throws IOException {
        MediaExtractor ex=new MediaExtractor();
        MediaCodec codec=null;
        try (ParcelFileDescriptor sink=ParcelFileDescriptor.open(output,ParcelFileDescriptor.MODE_WRITE_ONLY
                |ParcelFileDescriptor.MODE_CREATE|ParcelFileDescriptor.MODE_TRUNCATE);
             FileOutputStream file=new ParcelFileDescriptor.AutoCloseOutputStream(sink)) {
            MediaFormat format=select(ex,ctx,uri);
            Info info=new Info(format);
            if (info.duration > 0 && info.duration < 7L * 3600 * 1000000) {
                long estimate=(long)((double)(length>0?length*1000000L:info.duration)/1000000 *
                        ((long)info.rate * Math.min(2, info.channels) * 2));
                if (estimate + 32L * 1024 * 1024 > output.getParentFile().getUsableSpace())
                    throw new IOException("可用空间不足，处理及导出大约需要 " +
                            (estimate / 1048576 + 33) + " MB");
            }
            PcmWriter writer=new PcmWriter(file.getChannel(),start,length);
            String mime=format.getString(MediaFormat.KEY_MIME);
            if ("audio/mpeg".equals(mime)) {
                AssetFileDescriptor descriptor=null;
                try { descriptor=ctx.getContentResolver().openAssetFileDescriptor(uri,"r"); }
                catch (IOException ignored) {}
                if (descriptor!=null) {
                    try (AssetFileDescriptor afd=descriptor) {
                        if (fastMp3(afd.getParcelFileDescriptor().getFd(),afd.getStartOffset(),
                                afd.getLength(),sink.getFd(),info.rate,info.channels,info.duration,start,length,progress))
                            return info;
                        writer.dest.truncate(0).position(0);
                    }
                }
            }
            if ("audio/raw".equals(mime)) {
                writer.configure(format);
                ByteBuffer data=ByteBuffer.allocateDirect(256*1024);
                while (!writer.done && ex.getSampleTime() >= 0) {
                    progress.decoded(ex.getSampleTime(),info.duration);
                    long needed=ex.getSampleSize();
                    if (needed>16*1024*1024) throw new IOException("单个音频帧过大");
                    if (needed>data.capacity()) data=ByteBuffer.allocateDirect((int)needed);
                    data.clear();
                    int n=ex.readSampleData(data,0);
                    if (n<0) break;
                    data.position(0).limit(n);
                    writer.write(data);
                    if (!ex.advance()) break;
                }
            } else {
                codec=MediaCodec.createDecoderByType(mime);
                codec.configure(format,null,null,0);
                codec.start();
                boolean sent=false, ended=false, stalled=false;
                MediaCodec.BufferInfo bi=new MediaCodec.BufferInfo();
                long last=SystemClock.elapsedRealtime();
                while (!ended && !writer.done) {
                    progress.decoded(Math.max(0,bi.presentationTimeUs),info.duration);
                    if (SystemClock.elapsedRealtime()-last>30000)
                        throw new IOException("解码超时，请更换音频或重新导出原文件");
                    boolean advanced=false;
                    // Fill the codec's input queue before waiting for decoded PCM.
                    // Waiting on each MP3 frame separately serializes the two sides.
                    for (int packet=0;packet<12 && !sent;packet++) {
                        int idx=codec.dequeueInputBuffer(0);
                        if (idx<0) break;
                        advanced=true;
                        ByteBuffer buf=codec.getInputBuffer(idx);
                        int n=ex.readSampleData(buf,0);
                        if (n<0) {
                            codec.queueInputBuffer(idx,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            sent=true;
                        } else {
                            codec.queueInputBuffer(idx,0,n,ex.getSampleTime(),0);
                            ex.advance();
                        }
                    }
                    int idx=codec.dequeueOutputBuffer(bi,sent||stalled?3000:0);
                    if (idx==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        writer.configure(codec.getOutputFormat());
                    } else if (idx>=0) {
                        try {
                            if (bi.size>0 && (bi.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0) {
                                if (writer.channels==0) writer.configure(codec.getOutputFormat(idx));
                                ByteBuffer data=codec.getOutputBuffer(idx);
                                data.position(bi.offset).limit(bi.offset+bi.size);
                                writer.write(data);
                            }
                            ended=(bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;
                        } finally { codec.releaseOutputBuffer(idx,false); }
                    }
                    stalled=!advanced && idx==MediaCodec.INFO_TRY_AGAIN_LATER;
                    if (!stalled) last=SystemClock.elapsedRealtime();
                }
            }
            if (writer.dest.size()==0) throw new IOException("此文件解码后没有声音数据");
            info.rate=writer.rate;
            info.channels=writer.channels;
            return info;
        } catch (MediaCodec.CodecException | IllegalArgumentException e) {
            throw new IOException("系统无法解码此文件，请尝试 MP3、WAV、FLAC 或 M4A",e);
        } finally {
            if (codec!=null) codec.release();
            ex.release();
        }
    }

    private static final class PcmWriter {
        final FileChannel dest;
        int rate,channels,encoding;
        final ByteBuffer scratch=ByteBuffer.allocateDirect(65536).order(ByteOrder.LITTLE_ENDIAN);
        final int start,length;
        long seen;
        boolean done;
        PcmWriter(FileChannel dest,int begin,int seconds){this.dest=dest;start=begin;length=seconds;}
        void configure(MediaFormat f) throws IOException {
            int r=f.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            int c=f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            if (c<1 || c>2) throw new IOException("请使用单声道或双声道音频");
            if (channels!=0 && (c!=channels || r!=rate))
                throw new IOException("不支持中途改变采样率或声道数的音频");
            rate=r;
            channels=c;
            encoding=f.getInteger(MediaFormat.KEY_PCM_ENCODING,AudioFormat.ENCODING_PCM_16BIT);
        }
        void write(ByteBuffer src) throws IOException {
            if(length>0){
                int size=channels*(encoding==AudioFormat.ENCODING_PCM_16BIT?2:encoding==AudioFormat.ENCODING_PCM_8BIT?1:
                        encoding==AudioFormat.ENCODING_PCM_24BIT_PACKED?3:4);
                long limit=(long)(start+length)*rate*size;
                long first=Math.min(src.remaining(),Math.max(0,(long)start*rate*size-seen));
                int usable=(int)Math.min(src.remaining(),limit-seen);
                seen+=usable;
                done=seen>=limit;
                if(first>=usable)return;
                src.limit(src.position()+usable);src.position(src.position()+(int)first);
            }
            if (encoding==AudioFormat.ENCODING_PCM_16BIT) {
                while (src.hasRemaining()) dest.write(src);
                return;
            }
            src.order(ByteOrder.LITTLE_ENDIAN);
            while (src.hasRemaining()) {
                scratch.clear();
                while (scratch.remaining()>=2 && src.hasRemaining()) {
                    int value;
                    switch (encoding) {
                        case AudioFormat.ENCODING_PCM_8BIT: value=((src.get() & 255)-128)<<8; break;
                        case AudioFormat.ENCODING_PCM_FLOAT:
                            value=Math.max(-32768,Math.min(32767, Math.round(src.getFloat()*32768))); break;
                        case AudioFormat.ENCODING_PCM_24BIT_PACKED: src.get(); value=src.getShort(); break;
                        case AudioFormat.ENCODING_PCM_32BIT: value=src.getInt()>>16; break;
                        default: throw new IOException("系统返回了不支持的采样格式");
                    }
                    scratch.putShort((short)value);
                }
                scratch.flip();
                while (scratch.hasRemaining()) dest.write(scratch);
            }
        }
    }
}
