package io.github.edsuns.adblockclient;
import android.net.Uri;
import android.webkit.WebResourceRequest;
import java.util.Locale;
import java.util.Map;
public enum ResourceType {
 UNKNOWN(0),SCRIPT(1),IMAGE(2),CSS(4),XMLHTTPREQUEST(0x10),SUBDOCUMENT(0x40),FONT(0x80000),MEDIA(0x100000);
 public final int filterOption; ResourceType(int v){filterOption=v;}
 public static ResourceType from(WebResourceRequest r){
  if(r==null)return UNKNOWN;Map<String,String> h=r.getRequestHeaders();
  if(h!=null){String x=header(h,"X-Requested-With");if("XMLHttpRequest".equalsIgnoreCase(x))return XMLHTTPREQUEST;
   ResourceType a=accept(header(h,"Accept"));if(a!=null)return r.isForMainFrame()?UNKNOWN:a;}
  if(r.isForMainFrame())return UNKNOWN;return from(r.getUrl());
 }
 public static ResourceType from(Uri u){
  if(u==null||u.getPath()==null)return UNKNOWN;String p=u.getPath();int i=p.lastIndexOf('.');if(i<0||i==p.length()-1)return UNKNOWN;
  switch(p.substring(i+1).toLowerCase(Locale.ROOT)){
   case "js":case "mjs":return SCRIPT;case "css":return CSS;
   case "ttf":case "otf":case "woff":case "woff2":case "eot":return FONT;
   case "htm":case "html":return SUBDOCUMENT;
   case "png":case "jpg":case "jpeg":case "gif":case "webp":case "svg":case "ico":case "bmp":case "avif":case "apng":case "tif":case "tiff":return IMAGE;
   case "mp4":case "m4v":case "webm":case "mkv":case "mp3":case "m4a":case "aac":case "ogg":case "oga":case "wav":case "flac":case "mov":case "avi":case "3gp":case "mpeg":case "mpg":return MEDIA;
   default:return UNKNOWN;
  }
 }
 private static String header(Map<String,String> h,String k){for(Map.Entry<String,String> e:h.entrySet())if(e.getKey()!=null&&e.getKey().equalsIgnoreCase(k))return e.getValue();return null;}
 private static ResourceType accept(String a){
  if(a==null)return null;int i=a.indexOf(',');String x=(i<0?a:a.substring(0,i)).toLowerCase(Locale.ROOT);
  if(x.contains("image/"))return IMAGE;if(x.contains("/css"))return CSS;if(x.contains("javascript"))return SCRIPT;
  if(x.contains("text/html"))return SUBDOCUMENT;if(x.contains("font/"))return FONT;
  if(x.contains("audio/")||x.contains("video/")||x.contains("application/ogg"))return MEDIA;return null;
 }
}
