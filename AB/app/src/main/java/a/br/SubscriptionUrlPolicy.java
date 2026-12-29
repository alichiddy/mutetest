package a.br;
import java.net.URI;
import java.security.MessageDigest;
import java.util.Locale;
public final class SubscriptionUrlPolicy {
 private SubscriptionUrlPolicy(){}
 public static boolean isValidUrl(String v){
  if(v==null||v.trim().isEmpty())return false;
  try{URI u=new URI(v.trim());String s=u.getScheme();return u.getHost()!=null&&u.getUserInfo()==null&&("http".equalsIgnoreCase(s)||"https".equalsIgnoreCase(s));}
  catch(Exception e){return false;}
 }
 public static int countRules(String content){
  if(content==null)return 0;int n=0;
  for(String line:content.split("\\r?\\n")){String x=line.trim();if(!x.isEmpty()&&!x.startsWith("!")&&!x.startsWith("["))n++;}
  return n;
 }
 public static boolean isValidFilterText(String c){
  if(c==null||c.trim().isEmpty())return false;String v=c.trim();String h=v.substring(0,Math.min(512,v.length())).toLowerCase(Locale.ROOT);
  return !h.startsWith("<!doctype html")&&!h.startsWith("<html")&&!h.contains("<body")&&countRules(c)>0;
 }
 public static String canonicalUrl(String value){
  if(value==null)return "";
  String url=value.trim();
  if(url.equalsIgnoreCase("https://easylist.to/easylist/easylist.txt"))return "https://easylist-downloads.adblockplus.org/easylist.txt";
  if(url.equalsIgnoreCase("https://easylist.to/easylist/easyprivacy.txt"))return "https://easylist-downloads.adblockplus.org/easyprivacy.txt";
  return url;
 }
 public static String idForUrl(String url){
  try{byte[] d=MessageDigest.getInstance("SHA-256").digest(canonicalUrl(url).getBytes(java.nio.charset.StandardCharsets.UTF_8));StringBuilder b=new StringBuilder();for(int i=0;i<8;i++)b.append(String.format(Locale.ROOT,"%02x",d[i]));return b.toString();}
  catch(Exception e){throw new IllegalStateException(e);}
 }
}
