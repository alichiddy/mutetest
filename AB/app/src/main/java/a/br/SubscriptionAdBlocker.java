package a.br;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import io.github.edsuns.adblockclient.AdBlockClient;
import io.github.edsuns.adblockclient.MatchResult;
import io.github.edsuns.adblockclient.ResourceType;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/** App-wide native ABP filter engine and persistent subscription manager. */
public final class SubscriptionAdBlocker {
 private static final String TAG="ABAdBlock",PREFS="ab_filter_subscriptions",KEY_LISTS="subscriptions",KEY_ENABLED="enabled",KEY_INITIALIZED="initialized",KEY_SITE_RULES="site_rules";
 private static final long UPDATE_AGE_MS=7L*24L*60L*60L*1000L;
 private static final int MAX_LIST_BYTES=20*1024*1024,MAX_TOTAL_BYTES=40*1024*1024;
 private static final int MAX_SITE_RULES_PER_HOST=200,MAX_SITE_RULES_TOTAL=1000;
 private static volatile SubscriptionAdBlocker instance;
 private final Context app;
 private final SharedPreferences prefs;
 private final File directory;
 private final ExecutorService worker=Executors.newSingleThreadExecutor();
 private final Object engineLock=new Object();
 private final Map<WebView,String> mainDocumentUrls=Collections.synchronizedMap(new WeakHashMap<>());
 private final ArrayList<Subscription> subscriptions=new ArrayList<>();
 private final LinkedHashMap<String,ArrayList<String>> siteRules=new LinkedHashMap<>();
 private volatile AdBlockClient client;
 private volatile boolean enabled=true;
 private final AtomicLong blockedRequests=new AtomicLong();
 private volatile String lastBlockedResource="";
 private volatile String lastBlockedPage="";

 public static synchronized void initialize(Context c){if(instance==null)instance=new SubscriptionAdBlocker(c.getApplicationContext());}
 public static SubscriptionAdBlocker get(){return instance;}

 private SubscriptionAdBlocker(Context c){
  app=c;prefs=app.getSharedPreferences(PREFS,Context.MODE_PRIVATE);directory=new File(app.getFilesDir(),"adblock/subscriptions");
  if(!directory.exists()&&!directory.mkdirs())throw new IllegalStateException("Cannot create filter directory");
  enabled=prefs.getBoolean(KEY_ENABLED,true);loadSubscriptions();loadSiteRules();
  if(SubscriptionDefaultsPolicy.shouldInstallDefaults(prefs.getBoolean(KEY_INITIALIZED,false),subscriptions.size())){
   if(subscriptions.isEmpty()){
    subscriptions.add(new Subscription(SubscriptionUrlPolicy.idForUrl("https://easylist-downloads.adblockplus.org/easylist.txt"),"EasyList","https://easylist.to/easylist/easylist.txt",true,0,0,""));
    subscriptions.add(new Subscription(SubscriptionUrlPolicy.idForUrl("https://easylist-downloads.adblockplus.org/easyprivacy.txt"),"EasyPrivacy","https://easylist.to/easylist/easyprivacy.txt",true,0,0,""));
    saveSubscriptions();
   }
  }
  if(!prefs.getBoolean(KEY_INITIALIZED,false))prefs.edit().putBoolean(KEY_INITIALIZED,true).apply();
  client=new AdBlockClient();
  worker.execute(()->{
   rebuildEngine();boolean stale=false;
   for(Subscription sub:getSubscriptions())if(sub.enabled&&(!fileFor(sub.id).isFile()||System.currentTimeMillis()-sub.updatedAt>UPDATE_AGE_MS)){stale=true;downloadOne(sub.id);}
   if(stale)rebuildEngine();
  });
 }

 public boolean isEnabled(){return enabled;}
 public void setEnabled(boolean v){enabled=v;prefs.edit().putBoolean(KEY_ENABLED,v).apply();}
 public List<String> getSiteRules(String hostOrUrl){
  String host=WebsiteSettingsPolicy.normalizeHost(hostOrUrl);if(host==null)return Collections.emptyList();
  synchronized(siteRules){ArrayList<String> rules=siteRules.get(host);return rules==null?Collections.emptyList():Collections.unmodifiableList(new ArrayList<>(rules));}
 }
 public boolean addSiteRule(String hostOrUrl,String rawRule){return addSiteRule(hostOrUrl,rawRule,null);}
 public boolean addSiteRule(String hostOrUrl,String rawRule,Runnable onApplied){
  String host=WebsiteSettingsPolicy.normalizeHost(hostOrUrl);String rule=rawRule==null?"":rawRule.trim();
  if(host==null||!SiteAdBlockRulePolicy.isValid(host,rule))return false;
  synchronized(siteRules){
   ArrayList<String> rules=siteRules.get(host);
   if(rules!=null&&rules.contains(rule))return false;
   if((rules!=null&&rules.size()>=MAX_SITE_RULES_PER_HOST)||getSiteRuleCountLocked()>=MAX_SITE_RULES_TOTAL)return false;
   if(rules==null){rules=new ArrayList<>();siteRules.put(host,rules);}
   rules.add(rule);saveSiteRulesLocked();
  }
  worker.execute(()->{if(rebuildEngine()&&onApplied!=null)new Handler(Looper.getMainLooper()).post(onApplied);});return true;
 }
 public void removeSiteRule(String hostOrUrl,String rawRule){removeSiteRule(hostOrUrl,rawRule,null);}
 public void removeSiteRule(String hostOrUrl,String rawRule,Runnable onApplied){
  String host=WebsiteSettingsPolicy.normalizeHost(hostOrUrl);if(host==null||rawRule==null)return;
  boolean changed=false;
  synchronized(siteRules){ArrayList<String> rules=siteRules.get(host);if(rules!=null){changed=rules.remove(rawRule);if(rules.isEmpty())siteRules.remove(host);if(changed)saveSiteRulesLocked();}}
  if(changed)worker.execute(()->{if(rebuildEngine()&&onApplied!=null)new Handler(Looper.getMainLooper()).post(onApplied);});
 }
 public void clearSiteRules(String hostOrUrl){clearSiteRules(hostOrUrl,null);}
 public void clearSiteRules(String hostOrUrl,Runnable onApplied){
  String host=WebsiteSettingsPolicy.normalizeHost(hostOrUrl);if(host==null)return;
  boolean changed;
  synchronized(siteRules){changed=siteRules.remove(host)!=null;if(changed)saveSiteRulesLocked();}
  if(changed)worker.execute(()->{if(rebuildEngine()&&onApplied!=null)new Handler(Looper.getMainLooper()).post(onApplied);});
 }
 public static String diagnosticSummary(){
  SubscriptionAdBlocker manager=instance;
  if(manager==null)return "Ad filters: unavailable";
  return "Ad filters: "+(manager.enabled?"on":"off")+
   "; loaded rules: "+manager.getFilterCount()+
   "; custom site rules: "+manager.getSiteRuleCount()+
   "; blocked requests: "+manager.blockedRequests.get()+
   "; last blocked resource: "+(manager.lastBlockedResource.isEmpty()?"none":manager.lastBlockedResource)+
   "; last blocked page: "+(manager.lastBlockedPage.isEmpty()?"none":manager.lastBlockedPage);
 }
 private int getSiteRuleCount(){synchronized(siteRules){return getSiteRuleCountLocked();}}
 private int getSiteRuleCountLocked(){int count=0;for(ArrayList<String> rules:siteRules.values())count+=rules.size();return count;}
 public int getFilterCount(){synchronized(engineLock){return client==null?0:client.getFiltersCount();}}
 public List<Subscription> getSubscriptions(){synchronized(subscriptions){return Collections.unmodifiableList(new ArrayList<>(subscriptions));}}

 public boolean addSubscription(String name,String url){
  String n=name==null?"":name.trim(),u=url==null?"":url.trim();
  if(n.isEmpty()||!SubscriptionUrlPolicy.isValidUrl(u))return false;
  String id=SubscriptionUrlPolicy.idForUrl(u);
  synchronized(subscriptions){for(Subscription s:subscriptions)if(s.id.equals(id))return false;subscriptions.add(new Subscription(id,n,u,true,0,0,""));saveSubscriptionsLocked();}
  worker.execute(()->{downloadOne(id);rebuildEngine();});return true;
 }
 public void renameSubscription(String id,String name){
  if(name==null||name.trim().isEmpty())return;
  updateRecord(id,s->new Subscription(s.id,name.trim(),s.url,s.enabled,s.updatedAt,s.ruleCount,s.lastError));
 }
 public void setSubscriptionEnabled(String id,boolean v){
  updateRecord(id,s->new Subscription(s.id,s.name,s.url,v,s.updatedAt,s.ruleCount,s.lastError));worker.execute(()->rebuildEngine());
 }
 public void updateSubscription(String id){worker.execute(()->{downloadOne(id);rebuildEngine();});}
 public void updateAll(){worker.execute(()->{for(Subscription s:getSubscriptions())downloadOne(s.id);rebuildEngine();});}
 public void removeSubscription(String id){
  synchronized(subscriptions){for(int i=subscriptions.size()-1;i>=0;i--)if(subscriptions.get(i).id.equals(id))subscriptions.remove(i);saveSubscriptionsLocked();}
  File f=fileFor(id);if(f.exists())f.delete();worker.execute(()->rebuildEngine());
 }

 private interface Transform{Subscription apply(Subscription s);}
 private void updateRecord(String id,Transform t){
  synchronized(subscriptions){for(int i=0;i<subscriptions.size();i++)if(subscriptions.get(i).id.equals(id)){subscriptions.set(i,t.apply(subscriptions.get(i)));break;}saveSubscriptionsLocked();}
 }
 private void loadSubscriptions(){
  try{
   JSONArray a=new JSONArray(prefs.getString(KEY_LISTS,"[]"));
   for(int i=0;i<a.length();i++){JSONObject o=a.optJSONObject(i);if(o==null)continue;String n=o.optString("name",""),u=o.optString("url","");
    if(n.isEmpty()||!SubscriptionUrlPolicy.isValidUrl(u))continue;
    subscriptions.add(new Subscription(SubscriptionUrlPolicy.idForUrl(u),n,u,o.optBoolean("enabled",true),o.optLong("updatedAt",0),o.optInt("ruleCount",0),o.optString("lastError","")));
   }
  }catch(Exception e){Log.w(TAG,"Could not read subscriptions",e);}
 }
 private void loadSiteRules(){
  try{
   JSONArray a=new JSONArray(prefs.getString(KEY_SITE_RULES,"[]"));
   synchronized(siteRules){
    for(int i=0;i<a.length();i++){JSONObject o=a.optJSONObject(i);if(o==null)continue;
     String host=WebsiteSettingsPolicy.normalizeHost(o.optString("host","")),rule=o.optString("rule","");
     if(host!=null&&SiteAdBlockRulePolicy.isValid(host,rule))siteRules.computeIfAbsent(host,k->new ArrayList<>()).add(rule);
    }
   }
  }catch(Exception e){Log.w(TAG,"Could not read site-specific filter rules",e);}
 }
 private void saveSiteRulesLocked(){
  JSONArray a=new JSONArray();
  for(Map.Entry<String,ArrayList<String>> entry:siteRules.entrySet())for(String rule:entry.getValue()){
   JSONObject o=new JSONObject();try{o.put("host",entry.getKey());o.put("rule",rule);}catch(Exception ignored){}a.put(o);
  }
  prefs.edit().putString(KEY_SITE_RULES,a.toString()).apply();
 }
 private void saveSubscriptions(){synchronized(subscriptions){saveSubscriptionsLocked();}}
 private void saveSubscriptionsLocked(){
  JSONArray a=new JSONArray();
  for(Subscription s:subscriptions){JSONObject o=new JSONObject();try{o.put("name",s.name);o.put("url",s.url);o.put("enabled",s.enabled);o.put("updatedAt",s.updatedAt);o.put("ruleCount",s.ruleCount);o.put("lastError",s.lastError);}catch(Exception ignored){}a.put(o);}
  prefs.edit().putString(KEY_LISTS,a.toString()).apply();
 }
 private File fileFor(String id){return new File(directory,id+".txt");}

 private void downloadOne(String id){
  Subscription target=null;for(Subscription s:getSubscriptions())if(s.id.equals(id)){target=s;break;}if(target==null)return;
  HttpURLConnection conn=null;
  try{
   conn=(HttpURLConnection)new URL(target.url).openConnection();conn.setInstanceFollowRedirects(true);conn.setConnectTimeout(18000);conn.setReadTimeout(25000);
   conn.setRequestProperty("User-Agent","A B Browser/1.7");conn.setRequestProperty("Accept-Encoding","identity");conn.setRequestProperty("Accept","text/plain,*/*");
   int status=conn.getResponseCode();if(status!=200)throw new IOException("HTTP "+status);
   byte[] data=readLimited(conn.getInputStream(),MAX_LIST_BYTES);String text=new String(data,StandardCharsets.UTF_8);
   if(!text.isEmpty()&&text.charAt(0)==0xFEFF){text=text.substring(1);data=text.getBytes(StandardCharsets.UTF_8);}
   if(!SubscriptionUrlPolicy.isValidFilterText(text))throw new IOException("Response is not a valid filter list");
   File tmp=new File(directory,id+".tmp");try(FileOutputStream out=new FileOutputStream(tmp)){out.write(data);out.getFD().sync();}
   File dest=fileFor(id);if(dest.exists()&&!dest.delete())throw new IOException("Cannot replace previous filter file");
   if(!tmp.renameTo(dest))throw new IOException("Cannot install downloaded filter file");
   int count=SubscriptionUrlPolicy.countRules(text);long now=System.currentTimeMillis();
   updateRecord(id,s->new Subscription(s.id,s.name,s.url,s.enabled,now,count,""));
  }catch(Exception e){
   String msg=e.getClass().getSimpleName();
   updateRecord(id,s->new Subscription(s.id,s.name,s.url,s.enabled,s.updatedAt,s.ruleCount,msg));Log.w(TAG,"Filter download failed for subscription "+id+" ("+msg+")");
  }finally{if(conn!=null)conn.disconnect();}
 }
 private static byte[] readLimited(InputStream in,int max)throws Exception{
  try(InputStream input=in;ByteArrayOutputStream out=new ByteArrayOutputStream()){
   byte[] b=new byte[16384];int total=0,n;while((n=input.read(b))!=-1){total+=n;if(total>max)throw new IOException("Filter list exceeds size limit");out.write(b,0,n);}return out.toByteArray();
  }
 }
 private boolean rebuildEngine(){
  AdBlockClient next=null;
  try{
   ByteArrayOutputStream all=new ByteArrayOutputStream();
   for(Subscription s:getSubscriptions()){
    if(!s.enabled)continue;File f=fileFor(s.id);if(!f.isFile())continue;
    try(InputStream in=new FileInputStream(f)){byte[] data=readLimited(in,MAX_LIST_BYTES);if(all.size()+data.length+2>MAX_TOTAL_BYTES)throw new IOException("Combined filters exceed size limit");all.write(data);all.write(10);all.write(10);}
   }
   synchronized(siteRules){
    for(Map.Entry<String,ArrayList<String>> entry:siteRules.entrySet())for(String rule:entry.getValue()){
     String scoped=SiteAdBlockRulePolicy.compile(entry.getKey(),rule);
     if(scoped!=null){byte[] data=(scoped+"\n").getBytes(StandardCharsets.UTF_8);if(all.size()+data.length>MAX_TOTAL_BYTES)throw new IOException("Combined filters exceed size limit");all.write(data);}
    }
   }
   next=new AdBlockClient();if(all.size()>0)next.loadBasicData(all.toByteArray());
   synchronized(engineLock){AdBlockClient old=client;client=next;next=null;if(old!=null)old.close();}
   return true;
  }catch(Throwable e){if(next!=null)try{next.close();}catch(Throwable ignored){}Log.w(TAG,"Could not rebuild filter engine; previous rules retained",e);return false;}
 }

 public static WebResourceResponse shouldIntercept(WebView view,WebResourceRequest request){
  SubscriptionAdBlocker manager=instance;
  return manager==null?null:manager.shouldInterceptInternal(view,request);
 }
 private WebResourceResponse shouldInterceptInternal(WebView view,WebResourceRequest request){
  if(!enabled||view==null||request==null||request.getUrl()==null)return null;
  String page;
  if(request.isForMainFrame()){
   page=request.getUrl().toString();
   mainDocumentUrls.put(view,page);
  }else{
   page=mainDocumentUrls.get(view);
  }
  if(page==null||!isWebUrl(page))return null;
  try{
   MatchResult result;synchronized(engineLock){if(client==null)return null;result=client.matches(request.getUrl().toString(),page,ResourceType.from(request));}
   if(result!=null&&result.shouldBlock){
    blockedRequests.incrementAndGet();
    lastBlockedResource=request.getUrl().getHost()+request.getUrl().getPath();
    lastBlockedPage=Uri.parse(page).getHost();
    return new WebResourceResponse("text/plain","UTF-8",new ByteArrayInputStream(new byte[0]));
   }
  }catch(Throwable e){Log.w(TAG,"Filter match failed",e);}
  return null;
 }
 public static void applyCosmeticFilters(WebView view,String url){
  SubscriptionAdBlocker manager=instance;
  if(manager!=null)manager.applyCosmeticFiltersInternal(view,url);
 }
 private void applyCosmeticFiltersInternal(WebView view,String url){
  if(!enabled||view==null||!isWebUrl(url))return;
  try{
   String selectors;String[] rules;synchronized(engineLock){if(client==null)return;selectors=client.getElementHidingSelectors(url);rules=client.getCssRules(url);}
   StringBuilder css=new StringBuilder();if(selectors!=null&&!selectors.trim().isEmpty())css.append(selectors).append("{display:none!important;}\n");
   if(rules!=null)for(String rule:rules)if(rule!=null)css.append(rule).append('\n');
   if(css.length()==0)return;
   String js="(function(css){try{var s=document.getElementById('__ab_subscription_filters');if(!s){s=document.createElement('style');s.id='__ab_subscription_filters';(document.head||document.documentElement).appendChild(s);}s.textContent=css;}catch(e){}})("+JSONObject.quote(css.toString())+")";
   view.evaluateJavascript(js,null);
  }catch(Throwable e){Log.w(TAG,"Cosmetic filter injection failed",e);}
 }
 public static void setupWebView(WebView view){}
 public static void onPageStarted(WebView view,String url){
  SubscriptionAdBlocker manager=instance;
  if(manager!=null)manager.onPageStartedInternal(view,url);
 }
 private void onPageStartedInternal(WebView view,String url){
  if(view==null)return;
  if(isWebUrl(url))mainDocumentUrls.put(view,url);else mainDocumentUrls.remove(view);
 }
 private static boolean isWebUrl(String u){if(u==null)return false;String s=Uri.parse(u).getScheme();return "http".equalsIgnoreCase(s)||"https".equalsIgnoreCase(s);}

 public static final class Subscription {
  public final String id,name,url,lastError;public final boolean enabled;public final long updatedAt;public final int ruleCount;
  Subscription(String id,String name,String url,boolean enabled,long updatedAt,int ruleCount,String lastError){this.id=id;this.name=name;this.url=url;this.enabled=enabled;this.updatedAt=updatedAt;this.ruleCount=ruleCount;this.lastError=lastError==null?"":lastError;}
 }
}
