package org.wolfnative.library;

import java.io.*;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.*;

/** Resolve dated title bars only when a release note supplies an unambiguous version. */
final class ReleaseHistory {
    private static final String DATE="(0?[1-9]|1[0-2])[/.-](0?[1-9]|[12][0-9]|3[01])";
    private static final Pattern SUFFIX=Pattern.compile("^"+DATE+"$");
    private static final Pattern ENTRY=Pattern.compile("(?im)^\\s*(?:[12]\\d{3}[/.-])?"+DATE+
            "[ \\t]+v(?:er(?:sion)?)?\\.?[ \\t]*(\\d+(?:\\.\\d+)+[a-z]?)(?![\\w.])");
    private static final Pattern README=Pattern.compile("(?i)^(?:read[ _-]?me|りどみ|お読みください)(?:[ _.-].*)?\\.txt$");
    private static final Pattern VERSION=Pattern.compile("(?i)(?:^|[^a-z0-9])v(?:er(?:sion)?)?\\.?\\s*(\\d+(?:\\.\\d+)+[a-z]?)(?![a-z0-9.])");
    static boolean isReadme(String name) { return README.matcher(name).matches(); }
    static boolean wanted(String name) {
        if (isReadme(name)) return true;
        switch (name.toLowerCase(Locale.ROOT)) {
            case "更新履歴.txt": case "変更履歴.txt": case "更新情報.txt":
            case "changelog.txt": case "history.txt": case "updates.txt": return true;
            default: return false;
        }
    }
    static String date(String suffix) {
        Matcher m=SUFFIX.matcher(Normalizer.normalize(suffix,Normalizer.Form.NFKC).trim());
        return m.matches()?key(m):"";
    }
    private static String key(Matcher m) {
        return Integer.parseInt(m.group(1))+"/"+Integer.parseInt(m.group(2));
    }
    static String read(InputStream in,String date) throws IOException {
        if (date.isEmpty()) return "";
        Matcher m=ENTRY.matcher(document(in));
        String result="";
        while(m.find()) if(date.equals(key(m))) {
            String version="v"+m.group(3);
            if(!result.isEmpty() && !version.equals(result)) return "";
            result=version;
        }
        return result;
    }
    private static String document(InputStream in) throws IOException {
        byte[] bytes=new byte[256*1024+1];
        int n=0,r;
        while(n<bytes.length && (r=in.read(bytes,n,bytes.length-n))>0) n+=r;
        if(n==bytes.length) return "";
        String text=new String(bytes,0,n,StandardCharsets.UTF_8);
        if(text.indexOf('\ufffd')>=0) text=new String(bytes,0,n,Charset.forName("windows-31j"));
        return Normalizer.normalize(text.replace("\ufeff",""),Normalizer.Form.NFKC).trim();
    }
    static String readme(InputStream in,String name,String title) throws IOException {
        if (!isReadme(name)) return "";
        String header=document(in).split("[\\r\\n]",2)[0].trim();
        Matcher line=VERSION.matcher(header);
        if (!line.find()) return "";
        String value=line.group(1);
        if (line.find()) return "";
        // Never treat engine requirements, translation notes or a changelog as a release.
        Matcher file=VERSION.matcher(name.substring(0,name.length()-4));
        if (file.find()) return value.equalsIgnoreCase(file.group(1)) ? "v"+value : "";
        String game=Normalizer.normalize(title,Normalizer.Form.NFKC).trim().toLowerCase(Locale.ROOT);
        return !game.isEmpty() && header.toLowerCase(Locale.ROOT).contains(game) ? "v"+value : "";
    }

    // Older imports omitted the root documentation. Match a verified pair of data files,
    // never a folder name or a title shared by different game revisions.
    static String archived(InputStream catalog,String date,File dat,File events) throws Exception {
        Properties known=new Properties();
        known.load(catalog);
        String prefix=(date.isEmpty()?"readme":date)+":"+dat.length()+":"+events.length()+":";
        if(known.stringPropertyNames().stream().noneMatch(k->k.startsWith(prefix))) return "";
        MessageDigest hash=MessageDigest.getInstance("SHA-256");
        byte[] buf=new byte[16384];
        for(File f:new File[]{dat,events}) try(InputStream in=new FileInputStream(f)) {
            for(int n;(n=in.read(buf))>0;) hash.update(buf,0,n);
        }
        StringBuilder k=new StringBuilder(prefix);
        for(byte b:hash.digest()) k.append(String.format(Locale.ROOT,"%02x",b&255));
        return known.getProperty(k.toString(),"");
    }
}
