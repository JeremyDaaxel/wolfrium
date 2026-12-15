package org.wolfnative.library;

import android.content.res.AssetManager;
import android.os.SystemClock;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** One local, read-only session. Only game data and the imported game fonts are indexed. */
final class BrowserPlayer implements Closeable {
    private static BrowserPlayer current;
    private final String prefix = "/" + UUID.randomUUID() + "/";
    private final AssetManager assets;
    private final List<File> files = new ArrayList<>();
    private final List<Integer> core = new ArrayList<>();
    private final JSONArray index = new JSONArray();
    private final ServerSocket listener;
    private final String host;
    private final byte[] manifest;
    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(0, 12, 15, TimeUnit.SECONDS, new SynchronousQueue<>());
    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
    private volatile long last = SystemClock.elapsedRealtime();
    private long coreLength;
    private static final Set<String> STATIC = new HashSet<>(Arrays.asList("index.html","player.js","wolf.mjs","wolf-worker.mjs","audio-worklet.mjs","wolf_bg.wasm","font.ttf","soundfont.sf2"));
    static synchronized String start(AssetManager assets, File game, String title, String engine) throws Exception {
        if (current != null) current.close();
        current = new BrowserPlayer(assets,game,title,engine);
        new Thread(current::serve,"WolfriumWeb").start();
        return "http://" + current.host + current.prefix;
    }
    private BrowserPlayer(AssetManager assets,File game,String title,String engine) throws Exception {
        this.assets=assets;
        File root=new File(game,"Data");
        if (!root.isDirectory() || !root.getCanonicalFile().getParentFile().equals(game.getCanonicalFile()))
            throw new IOException("Data no disponible");
        try(InputStream ignored=assets.open("lab/wolf_bg.wasm")) {}
        list(root,"Data/");
        // The native importer packages the fonts distributed alongside Game.exe here.
        // Retrom resolves them at the virtual project root. Never index other JSON or saves.
        File fonts = new File(game,"json/fonts");
        if (fonts.getCanonicalFile().equals(new File(game.getCanonicalFile(),"json/fonts"))) {
            File[] entries = fonts.listFiles();
            if (entries != null) for (File font : entries) {
                String name = font.getName(), lower = name.toLowerCase(Locale.ROOT);
                if (name.startsWith(".") || name.contains("\\") || !font.isFile() ||
                        java.nio.file.Files.isSymbolicLink(font.toPath()) ||
                        !(lower.endsWith(".ttf") || lower.endsWith(".ttc") || lower.endsWith(".otf"))) continue;
                index.put(new JSONObject().put("path",name).put("sizeBytes",font.length()));
                files.add(font);
            }
        }
        manifest=new JSONObject().put("title",title).put("engine",engine).put("files",index)
            .toString().getBytes(StandardCharsets.UTF_8);
        listener=new ServerSocket(0,12,InetAddress.getByName("127.0.0.1"));
        listener.setSoTimeout(15000);
        host="127.0.0.1:"+listener.getLocalPort();
    }
    private void list(File dir,String path) throws Exception {
        File[] children=dir.listFiles();
        if(children==null)return;
        for(File f:children){
            String name=f.getName(), lower=name.toLowerCase(Locale.ROOT);
            if(name.startsWith(".") || name.contains("\\") || lower.equals("save") || lower.equals("saves") ||
                    lower.endsWith(".sav") || lower.endsWith(".exe") || lower.endsWith(".dll") ||
                    java.nio.file.Files.isSymbolicLink(f.toPath()))continue;
            if(f.isDirectory()){ list(f,path+name+"/"); continue; }
            if(!f.isFile())continue;
            String rel=path+name;
            long size=f.length();
            if((path.equalsIgnoreCase("Data/BasicData/") || path.equalsIgnoreCase("Data/MapData/")) &&
                (lower.endsWith(".dat") || lower.endsWith(".project") || lower.endsWith(".mps"))){
                core.add(files.size());coreLength+=8+size;
            }
            index.put(new JSONObject().put("path",rel).put("sizeBytes",size));
            files.add(f);
        }
    }
    private void serve(){
        try{
            while(!listener.isClosed() && SystemClock.elapsedRealtime()-last<1800000L){
                try{
                    Socket s=listener.accept();
                    sockets.add(s);
                    try{pool.execute(()->reply(s));}
                    catch(RejectedExecutionException e){sockets.remove(s);s.close();}
                }catch(SocketTimeoutException idle){ /* periodically check session lifetime */ }
            }
        }catch(IOException closed){ /* session replaced */ }
        finally{close();}
    }
    @Override public void close(){
        try{listener.close();}catch(IOException ignored){}
        for(Socket s:sockets)try{s.close();}catch(IOException ignored){}
        pool.shutdownNow();
    }
    private static void copy(InputStream in,OutputStream out,long size,byte[] buf)throws IOException{
        while(size>0){
            int n=in.read(buf,0,(int)Math.min(buf.length,size));
            if(n<0)throw new EOFException();
            out.write(buf,0,n);size-=n;
        }
    }
    private static void header(OutputStream out,String type,long length,String range)throws IOException{
        String head="HTTP/1.1 "+(range==null?"200 OK":"206 Partial Content")+"\r\nConnection: close\r\n"+
            "Content-Type: "+type+"\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\n"+
            "Cross-Origin-Opener-Policy: same-origin\r\nCross-Origin-Embedder-Policy: require-corp\r\n"+
            "Cross-Origin-Resource-Policy: same-origin\r\nX-Content-Type-Options: nosniff\r\n"+
            "Content-Security-Policy: default-src 'self'; connect-src 'self' blob:; worker-src 'self' blob:; script-src 'self' 'wasm-unsafe-eval' 'unsafe-eval' blob:; style-src 'self' 'unsafe-inline'; img-src 'self' blob: data:; media-src 'self' blob:; frame-ancestors 'none'; base-uri 'none'; form-action 'none'\r\n"+
            (length<0?"":"Content-Length: "+length+"\r\n")+(range==null?"":"Content-Range: "+range+"\r\n")+"\r\n";
        out.write(head.getBytes(StandardCharsets.US_ASCII));
    }
    private void reply(Socket client){
        try(Socket s=client){
            s.setSoTimeout(6000);
            DataOutputStream out=new DataOutputStream(new BufferedOutputStream(s.getOutputStream(),32768));
            BufferedInputStream in=new BufferedInputStream(s.getInputStream());
            byte[] req=new byte[16384];int pos=0;
            while(pos<req.length){
                int b=in.read();if(b<0)return;req[pos++]=(byte)b;
                if(pos>=4 && req[pos-4]==13 && req[pos-3]==10 && req[pos-2]==13 && b==10)break;
            }
            if(pos==req.length)return;
            String[] lines=new String(req,0,pos,StandardCharsets.US_ASCII).split("\r\n");
            String[] parts=lines[0].split(" ");
            String requestedHost="",range=null;
            for(String line:lines){
                int colon=line.indexOf(':'); if(colon<=0)continue;
                String h=line.substring(0,colon).toLowerCase(Locale.ROOT),v=line.substring(colon+1).trim();
                if(h.equals("host"))requestedHost=v;
                if(h.equals("range"))range=v;
            }
            if(parts.length!=3 || !parts[0].equals("GET") || !host.equals(requestedHost) || !parts[1].startsWith(prefix)){
                out.writeBytes("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n");out.flush();return;
            }
            String key=parts[1].substring(prefix.length());
            if(key.isEmpty())key="index.html";
            last=SystemClock.elapsedRealtime();
            byte[] buf=new byte[65536];
            String binary="application/octet-stream";
            if(key.equals("manifest")){
                header(out,"application/json",manifest.length,null);out.write(manifest);
            }else if(key.equals("core")){
                header(out,binary,coreLength,null);
                for(int id:core){
                    File f=files.get(id);
                    out.writeInt(id);out.writeInt((int)f.length());
                    try(FileInputStream data=new FileInputStream(f)){copy(data,out,f.length(),buf);}
                }
            }else if(key.matches("file/[0-9]{1,8}")){
                int id=Integer.parseInt(key.substring(5)); if(id>=files.size())return;
                File f=files.get(id);long n=f.length(),a=0,b=n-1;
                if(range!=null){
                    if(!range.matches("bytes=[0-9]+-[0-9]+"))return;
                    String[] bounds=range.substring(6).split("-");
                    a=Long.parseLong(bounds[0]);b=Math.min(b,Long.parseLong(bounds[1]));
                    if(a>b)return;
                }
                header(out,binary,b-a+1,range==null?null:"bytes "+a+"-"+b+"/"+n);
                try(FileInputStream data=new FileInputStream(f)){
                    data.getChannel().position(a);copy(data,out,b-a+1,buf);
                }
            }else if(STATIC.contains(key)){
                String mime=key.endsWith(".js")||key.endsWith(".mjs")?"text/javascript":
                    key.endsWith(".html")?"text/html; charset=utf-8":key.endsWith(".wasm")?"application/wasm":
                    key.endsWith(".ttf")?"font/ttf":binary;
                try(InputStream data=assets.open("lab/"+key,AssetManager.ACCESS_STREAMING)){
                    header(out,mime,data.available(),null);
                    for(int n;(n=data.read(buf))!=-1;)out.write(buf,0,n);
                }
            }else out.writeBytes("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n");
            out.flush();
        }catch(IOException|NumberFormatException ignored){ /* browser left or cancelled this read */ }
        finally{sockets.remove(client);}
    }
}
