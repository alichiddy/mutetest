/*
 * Copyright (c) 2017 DuckDuckGo
 * Licensed under the Apache License, Version 2.0.
 * See the included licenses/Apache-2.0.txt.
 * Adapted for A B Browser.
 */
package io.github.edsuns.adblockclient;
import android.net.Uri;
import java.util.Locale;
public final class AdBlockClient implements AutoCloseable {
 static { System.loadLibrary("adblock-client"); }
 private long nativeClientPointer,rawDataPointer,processedDataPointer;
 public AdBlockClient(){nativeClientPointer=createClient();setGenericElementHidingEnabled(nativeClientPointer,true);}
 public synchronized void loadBasicData(byte[] data){open();rawDataPointer=loadBasicData(nativeClientPointer,data,false);}
 public synchronized int getFiltersCount(){open();return getFiltersCount(nativeClientPointer);}
 public synchronized MatchResult matches(String url,String documentUrl,ResourceType type){
  open();String host=Uri.parse(documentUrl==null?"":documentUrl).getHost();
  if(host==null||url==null||type==null)return new MatchResult(false,null,null);
  host=host.toLowerCase(Locale.ROOT);if(host.startsWith("www."))host=host.substring(4);
  return matches(nativeClientPointer,url,host,type.filterOption);
 }
 public synchronized String getElementHidingSelectors(String url){open();return getElementHidingSelectors(nativeClientPointer,url);}
 public synchronized String[] getCssRules(String url){open();return getCssRules(nativeClientPointer,url);}
 public synchronized String[] getExtendedCssSelectors(String url){open();return getExtendedCssSelectors(nativeClientPointer,url);}
 public synchronized String[] getScriptlets(String url){open();return getScriptlets(nativeClientPointer,url);}
 private void open(){if(nativeClientPointer==0)throw new IllegalStateException("Closed");}
 @Override public synchronized void close(){if(nativeClientPointer!=0){releaseClient(nativeClientPointer,rawDataPointer,processedDataPointer);nativeClientPointer=0;}}
 private native long createClient();
 private native void releaseClient(long clientPointer,long rawDataPointer,long processedDataPointer);
 private native boolean isGenericElementHidingEnabled(long clientPointer);
 private native void setGenericElementHidingEnabled(long clientPointer,boolean enabled);
 private native long loadBasicData(long clientPointer,byte[] data,boolean preserveRules);
 private native long loadProcessedData(long clientPointer,byte[] data);
 private native byte[] getProcessedData(long clientPointer);
 private native int getFiltersCount(long clientPointer);
 private native MatchResult matches(long clientPointer,String url,String firstPartyDomain,int filterOption);
 private native String getElementHidingSelectors(long clientPointer,String url);
 private native String[] getExtendedCssSelectors(long clientPointer,String url);
 private native String[] getCssRules(long clientPointer,String url);
 private native String[] getScriptlets(long clientPointer,String url);
}
