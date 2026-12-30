package a.br;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.webkit.WebView;

import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.Locale;

/** Via-style free selection for content that explicitly disables native text selection. */
final class FreeSelectController {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final String SCRIPT = """
(function(e,t,n,i,r,o,a,l,c){var u="__abFreeSelect";window[u]&&window[u].cancel();window.__abFreeSelectEverSelected=false;c=c||{x:0,y:0,width:n,height:i,l:0,t:0,r:n,b:i};var f=window.visualViewport,s=(f?f.width:window.innerWidth)/c.width,m=(f?f.height:window.innerHeight)/c.height,h=f?f.offsetLeft:0,g=f?f.offsetTop:0,v=h+(e-c.x)*s,w=g+(t-c.y)*m,p=document.elementFromPoint(v,w);if(!p)return!1;if("IFRAME"===p.tagName||"FRAME"===p.tagName){for(var y=p;y;y=y.parentElement){var E=window.getComputedStyle(y).transform;if(E&&"none"!==E){var _=E.slice(7,-1).split(",").map(Number);if(0!==E.indexOf("matrix(")||0!==_[1]||0!==_[2]||_[0]<=0||_[3]<=0)return!1}}var b=p.getBoundingClientRect(),S=b.width/p.offsetWidth,x=b.height/p.offsetHeight,N=c.x+(b.left+p.clientLeft*S-h)/s,T=c.y+(b.top+p.clientTop*x-g)/m,C=p.clientWidth*S/s,R=p.clientHeight*x/m;if(!(C>0&&R>0&&e>=N&&e<N+C&&t>=T&&t<T+R))return!1;for(var A=0;A<window.length;A++)if(window[A]===p.contentWindow)return{frame:A,bounds:{x:N,y:T,width:C,height:R,l:Math.max(c.l,N),t:Math.max(c.t,T),r:Math.min(c.r,N+C),b:Math.min(c.b,T+R)}};return!1}var F=O(p),P=F&&F.hasAttribute("href"),L=P?F.getAttribute("href"):null,M=[],I=!1,W=!1,k=["user-select","-webkit-user-select","-webkit-touch-callout"];function O(e){for(;e&&"A"!==e.tagName;)e=e.parentElement;return e}function H(e){for(var t=1===e.nodeType?e:e.parentElement;t;t=t.parentElement){var n=window.getComputedStyle(t);if("none"===n.display||"visible"!==n.visibility||0===Number(n.opacity))return!1}return!0}function J(e){if(!document.documentElement.contains(e.startContainer)||!H(e.startContainer))return null;for(var t=e.getClientRects(),n=0;n<t.length;n++){var i=t[n],r=Math.max(h+(c.l-c.x)*s,i.left),o=Math.min(h+(c.r-c.x)*s,i.right),a=Math.max(g+(c.t-c.y)*m,i.top),l=Math.min(g+(c.b-c.y)*m,i.bottom);if(!(o<=r||l<=a)){var d=(r+o)/2,u=(a+l)/2,f=document.elementFromPoint(d,u),v=e.startContainer.parentElement;if(f&&(f===v||f.contains(v)))return{x:d,y:u}}}return null}function U(){if(!W){W=!0;document.removeEventListener("selectionchange",B);window.removeEventListener("pagehide",X);P&&F.setAttribute("href",L);M.forEach(function(e){k.forEach(function(t,n){e.values[n]?e.node.style.setProperty(t,e.values[n],e.priorities[n]):e.node.style.removeProperty(t)});e.hadStyle||""!==e.node.getAttribute("style")||e.node.removeAttribute("style")});window[u]===D&&delete window[u]}}function X(){U();try{window.getSelection().removeAllRanges()}catch(e){}}function B(){if(!W){var e=!!String(window.getSelection());if(e!==I){I=e;e||U();if(e)window.__abFreeSelectEverSelected=true;window.__abFreeSelectChanged=e}}}var D={token:l,cancel:X,check:function(){if(W)return{selected:!1,text:""};var e=window.getSelection(),t=String(e);return t?{selected:!0,text:t}:{selected:!1,text:p.innerText||p.textContent||""}}};try{var K=function(){var e=F||p;if(!F)for(;e.parentElement&&e.parentElement!==document.body&&e.parentElement!==document.documentElement&&("inline"===(f=window.getComputedStyle(e).display)||"contents"===f);)e=e.parentElement;if(e===document.body||e===document.documentElement)return null;var t,n,i,o=null;function a(e){var t=Math.max(e.left-v,0,v-e.right)/s,n=Math.max(e.top-w,0,w-e.bottom)/m,i=t*t+n*n;return(F?t>6*r||n>2*r:i>r*r*4)?Infinity:i}function l(e){if(/\\S/.test(String(e)))for(var t=e.getClientRects(),n=0;n<t.length;n++){var i=t[n];if(!(i.width<=0||i.height<=0)){var r=a(i),l=w>=i.top&&w<=i.bottom;r<Infinity&&(!o||l&&!o.sameLine||l===o.sameLine&&r<o.distance)&&J(e)&&(o={range:e,distance:r,sameLine:l})}}}function d(e,t){var n=e.charCodeAt(t-1),i=e.charCodeAt(t);return n>=55296&&n<=56319&&i>=56320&&i<=57343}function c(e,t){if(!(t<0||t>=e.length)){d(e.data,t)&&t--;var n=t+1;d(e.data,n)&&n++;var i=document.createRange();i.setStart(e,t);i.setEnd(e,n);l(i)}}if(document.caretPositionFromPoint){if(t=document.caretPositionFromPoint(v,w)){n=t.offsetNode;i=t.offset}}else if(document.caretRangeFromPoint&&(t=document.caretRangeFromPoint(v,w))){n=t.startContainer;i=t.startOffset}if(n&&3===n.nodeType&&e.contains(n)&&O(n.parentElement)===F){for(var u=n.parentElement;!F&&u!==e;){var f;if("inline"!==(f=window.getComputedStyle(u).display)&&"contents"!==f)break;u=u.parentElement}if(F||u===e){c(n,i);c(n,i-1)}if(o&&0===o.distance)return o.range}function h(e,t,n){if(!(t>=n)){var i=document.createRange();i.setStart(e,t);i.setEnd(e,n);for(var r=i.getClientRects(),o=!1,c=0;c<r.length;c++)if(r[c].width>0&&r[c].height>0&&a(r[c])<Infinity){o=!0;break}if(o){var u=t+n>>1;d(e.data,u)&&u++;if(u<=t||u>=n)l(i);else{h(e,t,u);h(e,u,n)}}}}var g=document.createTreeWalker(e,NodeFilter.SHOW_ELEMENT|NodeFilter.SHOW_TEXT,{acceptNode:function(e){if(1===e.nodeType){var t=window.getComputedStyle(e);return"SCRIPT"===e.tagName||"STYLE"===e.tagName||"TEXTAREA"===e.tagName||"INPUT"===e.tagName||"A"===e.tagName&&e!==F||"none"===t.display||"visible"!==t.visibility||0===Number(t.opacity)||!F&&"inline"!==t.display&&"contents"!==t.display?NodeFilter.FILTER_REJECT:NodeFilter.FILTER_SKIP}return/\\S/.test(e.data)?NodeFilter.FILTER_ACCEPT:NodeFilter.FILTER_REJECT}},!1);if(H(e))for(;n=g.nextNode();)h(n,0,n.length);return o?o.range:null}();window.getSelection().removeAllRanges();P&&F.removeAttribute("href");for(var V=K?K.startContainer.parentElement:p;V;V=V.parentElement){var Y={node:V,hadStyle:V.hasAttribute("style"),values:[],priorities:[]};k.forEach(function(e){Y.values.push(V.style.getPropertyValue(e));Y.priorities.push(V.style.getPropertyPriority(e))});M.push(Y);k.forEach(function(e){V.style.setProperty(e,"-webkit-touch-callout"===e?"default":"text","important")})}window[u]=D;document.addEventListener("selectionchange",B);window.addEventListener("pagehide",X);var j=K?J(K):null;return j?{x:c.x+(j.x-h)/s,y:c.y+(j.y-g)/m}:{x:e,y:t}}catch(e){X();return!1}})(__X__,__Y__,__WW__,__WH__,__RADIUS__,"","ab","ab-free-select",null);
""";

    private FreeSelectController() {}

    static void start(WebView view, float x, float y, Runnable onUnavailable) {
        if (view == null || view.getWidth() <= 0 || view.getHeight() <= 0) {
            if (onUnavailable != null) onUnavailable.run();
            return;
        }
        float scale = Math.max(0.1f, view.getScale() * view.getResources().getDisplayMetrics().density);
        float width = view.getWidth() / scale;
        float height = view.getHeight() / scale;
        String js = SCRIPT
            .replace("__X__", String.format(Locale.US, "%.3f", x))
            .replace("__Y__", String.format(Locale.US, "%.3f", y))
            .replace("__WW__", String.format(Locale.US, "%.3f", width))
            .replace("__WH__", String.format(Locale.US, "%.3f", height))
            .replace("__RADIUS__", "24");
        String pageUrl = view.getUrl();
        view.evaluateJavascript(js, value -> {
            try {
                Object parsed = new JSONTokener(value == null ? "null" : value).nextValue();
                if (!(parsed instanceof JSONObject)) throw new IllegalStateException("No selectable text at this point");
                JSONObject point = (JSONObject) parsed;
                if (point.has("frame") || !point.has("x") || !point.has("y"))
                    throw new IllegalStateException("Text is inside a frame or unavailable");
                float px = (float) point.getDouble("x") * scale;
                float py = (float) point.getDouble("y") * scale;
                dispatchLongPress(view, px, py, pageUrl, onUnavailable);
            } catch (Throwable error) {
                if (onUnavailable != null) onUnavailable.run();
            }
        });
    }

    static void cancel(WebView view) {
        if (view != null) view.evaluateJavascript(
            "try{window.__abFreeSelect&&window.__abFreeSelect.cancel();}catch(e){}", null);
    }

    private static void dispatchLongPress(WebView view, float x, float y, String pageUrl, Runnable onUnavailable) {
        long downTime = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(downTime, downTime,
            MotionEvent.ACTION_DOWN, x, y, 0);
        view.dispatchTouchEvent(down);
        down.recycle();
        MAIN.postDelayed(() -> {
            if (view.getWindowToken() == null ||
                (pageUrl != null && !pageUrl.equals(view.getUrl()))) {
                MotionEvent cancelEvent = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(),
                    MotionEvent.ACTION_CANCEL, x, y, 0);
                view.dispatchTouchEvent(cancelEvent);
                cancelEvent.recycle();
                cancel(view);
                return;
            }
            long upTime = SystemClock.uptimeMillis();
            MotionEvent up = MotionEvent.obtain(downTime, upTime,
                MotionEvent.ACTION_UP, x, y, 0);
            view.dispatchTouchEvent(up);
            up.recycle();
            MAIN.postDelayed(() -> {
                if (pageUrl != null && !pageUrl.equals(view.getUrl())) return;
                view.evaluateJavascript(
                    "!!(window.__abFreeSelectEverSelected||String(window.getSelection()))",
                    selected -> {
                        if (!"true".equals(selected)) {
                            cancel(view);
                            if (onUnavailable != null) onUnavailable.run();
                        }
                    });
            }, 900L);
        }, ViewConfiguration.getLongPressTimeout() + 120L);
    }
}
