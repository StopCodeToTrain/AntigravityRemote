package com.antigravity.remote;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import androidx.annotation.NonNull;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * Dual-tier SPA-safe web UI translation bridge:
 * 1. Instant local dictionary + relative-time regexes in JS.
 * 2. Debounced batched online translation fallback with persistent SharedPreferences cache.
 */
public class WebTranslateBridge {

    private static final String CACHE_PREFS = "hakimi_translate_cache";
    private static final String KEY_CACHE_VERSION = "__cache_version__";
    private static final int CACHE_VERSION = 2;
    private static final String SEP_RAW = "\n~~~AGSEP~~~\n";
    private static final String SEP_REGEX = "\\s*~{2,4}\\s*AGSEP\\s*~{2,4}\\s*";
    private static final int MAX_BATCH_SIZE = 15;
    private static final int MAX_CACHE_ENTRIES = 1500;

    private static final Pattern PROTECTED_MODEL_PATTERN = Pattern.compile(
            "(?i)(^(gemini|claude|gpt|chatgpt|openai|anthropic|deepseek|qwen|llama|gemma|mistral|codestral|imagen|veo|genie|lyria|grok|kimi|sonnet|opus|haiku|o[1-9](?:[-\\s]|$)|antigravity)|"
                    + "\\b(gemini|claude|gpt[-\\s]?\\d|deepseek|qwen|llama|gemma|mistral|sonnet|opus|haiku|imagen|veo|genie|lyria|antigravity)\\b)"
    );
    private static final Pattern PROTECTED_ALLOWED_PREFIX = Pattern.compile(
            "(?i)^(ask|message|talk to|chat with|welcome to|sign in to|open|connect to)\\b"
    );
    private static final Pattern PROTECTED_BRAND_TOKEN = Pattern.compile(
            "(?i)^(google|github|gitlab|chrome|android|windows|macos|linux|mcp|api|sdk|cli|ssh|wsl|json|yaml|html|css|pro|flash|ultra|lite|mini|nano|max|neon|preview|beta|alpha|default|\\((high|low|medium|fast|thinking|default)\\))$"
    );
    private static final Pattern PROTECTED_TECH_ID = Pattern.compile(
            "^[a-zA-Z0-9][a-zA-Z0-9._/-]*[._/-][a-zA-Z0-9._/-]+$"
    );

    public interface ProxyPortProvider {
        int getProxyPort();
    }

    private final SharedPreferences cachePrefs;
    private final WebView webView;
    private final ProxyPortProvider proxyPortProvider;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private volatile boolean isShutdown = false;

    public WebTranslateBridge(@NonNull Context context, @NonNull WebView webView, @NonNull ProxyPortProvider proxyPortProvider) {
        this.cachePrefs = context.getApplicationContext().getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE);
        if (this.cachePrefs.getInt(KEY_CACHE_VERSION, 0) != CACHE_VERSION) {
            this.cachePrefs.edit().clear().putInt(KEY_CACHE_VERSION, CACHE_VERSION).apply();
        }
        this.webView = webView;
        this.proxyPortProvider = proxyPortProvider;
    }

    private static boolean isProtectedModelOrBrand(String text) {
        if (TextUtils.isEmpty(text)) {
            return true;
        }
        String t = text.trim();
        if (PROTECTED_BRAND_TOKEN.matcher(t).matches()) {
            return true;
        }
        if (!t.contains(" ") && PROTECTED_TECH_ID.matcher(t).matches()) {
            return true;
        }
        if (t.length() <= 80
                && !t.matches(".*[.!?]\\s+[A-Z].*")
                && PROTECTED_MODEL_PATTERN.matcher(t).find()
                && !PROTECTED_ALLOWED_PREFIX.matcher(t).find()) {
            return true;
        }
        return false;
    }

    @JavascriptInterface
    public void translateBatch(String itemsJson) {
        if (isShutdown || TextUtils.isEmpty(itemsJson)) {
            return;
        }
        executor.execute(() -> {
            if (isShutdown) {
                return;
            }
            try {
                JSONArray inputArray = new JSONArray(itemsJson);
                JSONObject resultMap = new JSONObject();
                List<String> toFetch = new ArrayList<>();

                for (int i = 0; i < inputArray.length() && toFetch.size() < MAX_BATCH_SIZE; i++) {
                    String item = inputArray.optString(i, "").trim();
                    if (item.isEmpty() || item.length() > 200 || isProtectedModelOrBrand(item)) {
                        continue;
                    }
                    String cached = cachePrefs.getString(item, null);
                    if (!TextUtils.isEmpty(cached)) {
                        resultMap.put(item, cached);
                    } else if (!toFetch.contains(item)) {
                        toFetch.add(item);
                    }
                }

                if (!toFetch.isEmpty()) {
                    fetchAndCache(toFetch, resultMap);
                }

                if (resultMap.length() > 0 && !isShutdown) {
                    String payload = resultMap.toString();
                    mainHandler.post(() -> {
                        if (!isShutdown && webView != null) {
                            webView.evaluateJavascript(
                                    "window.__agTranslator && window.__agTranslator.applyBatch(" + payload + ");",
                                    null
                            );
                        }
                    });
                }
            } catch (Exception ignored) {
                // Keep UI unaffected on malformed JSON or transient network errors.
            }
        });
    }

    private void fetchAndCache(List<String> toFetch, JSONObject resultMap) {
        if (cachePrefs.getAll().size() > MAX_CACHE_ENTRIES) {
            cachePrefs.edit().clear().apply();
        }
        SharedPreferences.Editor editor = cachePrefs.edit();
        boolean hasNewCache = false;

        if (toFetch.size() == 1) {
            String src = toFetch.get(0);
            String tr = callGoogleTranslate(src);
            if (!TextUtils.isEmpty(tr) && !tr.equals(src)) {
                try {
                    resultMap.put(src, tr);
                    editor.putString(src, tr);
                    hasNewCache = true;
                } catch (Exception ignored) {
                }
            }
        } else {
            StringBuilder joined = new StringBuilder();
            for (int i = 0; i < toFetch.size(); i++) {
                if (i > 0) {
                    joined.append(SEP_RAW);
                }
                joined.append(toFetch.get(i));
            }
            String combined = callGoogleTranslate(joined.toString());
            String[] parts = combined != null ? combined.split(SEP_REGEX, -1) : null;
            if (parts != null && parts.length == toFetch.size()) {
                for (int i = 0; i < toFetch.size(); i++) {
                    String src = toFetch.get(i);
                    String tr = parts[i].trim();
                    if (!TextUtils.isEmpty(tr) && !tr.equals(src)) {
                        try {
                            resultMap.put(src, tr);
                            editor.putString(src, tr);
                            hasNewCache = true;
                        } catch (Exception ignored) {
                        }
                    }
                }
            } else {
                for (String src : toFetch) {
                    if (isShutdown) {
                        break;
                    }
                    String tr = callGoogleTranslate(src);
                    if (!TextUtils.isEmpty(tr) && !tr.equals(src)) {
                        try {
                            resultMap.put(src, tr);
                            editor.putString(src, tr);
                            hasNewCache = true;
                        } catch (Exception ignored) {
                        }
                    }
                }
            }
        }

        if (hasNewCache) {
            editor.apply();
        }
    }

    private String callGoogleTranslate(String text) {
        HttpURLConnection conn = null;
        try {
            String encoded = URLEncoder.encode(text, "UTF-8");
            URL url = new URL("https://translate.googleapis.com/translate_a/single?client=gtx&sl=en&tl=zh-CN&dt=t&q=" + encoded);
            int proxyPort = proxyPortProvider != null ? proxyPortProvider.getProxyPort() : 0;
            if (proxyPort > 0) {
                Proxy proxy = new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", proxyPort));
                conn = (HttpURLConnection) url.openConnection(proxy);
            } else {
                conn = (HttpURLConnection) url.openConnection();
            }
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0");

            if (conn.getResponseCode() != 200) {
                return null;
            }
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line);
                }
            }
            JSONArray root = new JSONArray(sb.toString());
            JSONArray segments = root.optJSONArray(0);
            if (segments == null) {
                return null;
            }
            StringBuilder translated = new StringBuilder();
            for (int i = 0; i < segments.length(); i++) {
                JSONArray seg = segments.optJSONArray(i);
                if (seg != null) {
                    translated.append(seg.optString(0, ""));
                }
            }
            return translated.toString().trim();
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    public void shutdown() {
        isShutdown = true;
        executor.shutdownNow();
    }

    public static String buildTranslatorJs(boolean initialEnabled) {
        return "(function(){"
                + "if(window.__agTranslator){"
                + "window.__agTranslator.setEnabled(" + (initialEnabled ? "true" : "false") + ");"
                + "return;"
                + "}"
                + "var DICT={"
                + "'new conversation':'新建对话',"
                + "'new chat':'新建对话',"
                + "'new session':'新建会话',"
                + "'conversations':'对话列表',"
                + "'all conversations':'全部对话',"
                + "'recent':'最近',"
                + "'history':'历史记录',"
                + "'pinned':'已置顶',"
                + "'archive':'归档',"
                + "'archived':'已归档',"
                + "'unarchive':'取消归档',"
                + "'settings':'设置',"
                + "'preferences':'偏好设置',"
                + "'general':'通用',"
                + "'appearance':'外观',"
                + "'theme':'主题',"
                + "'dark':'深色',"
                + "'light':'浅色',"
                + "'system':'跟随系统',"
                + "'language':'语言',"
                + "'model':'模型',"
                + "'models':'模型',"
                + "'select model':'选择模型',"
                + "'thinking':'思考中',"
                + "'thinking...':'正在思考…',"
                + "'thought process':'思考过程',"
                + "'planning':'规划中',"
                + "'executing':'执行中',"
                + "'running':'运行中',"
                + "'completed':'已完成',"
                + "'done':'完成',"
                + "'failed':'失败',"
                + "'error':'错误',"
                + "'warning':'警告',"
                + "'send':'发送',"
                + "'stop':'停止',"
                + "'stop generating':'停止生成',"
                + "'cancel':'取消',"
                + "'confirm':'确认',"
                + "'save':'保存',"
                + "'saved':'已保存',"
                + "'close':'关闭',"
                + "'open':'打开',"
                + "'edit':'编辑',"
                + "'delete':'删除',"
                + "'remove':'移除',"
                + "'rename':'重命名',"
                + "'copy':'复制',"
                + "'copied':'已复制',"
                + "'copied!':'已复制!',"
                + "'paste':'粘贴',"
                + "'cut':'剪切',"
                + "'select all':'全选',"
                + "'clear':'清空',"
                + "'reset':'重置',"
                + "'apply':'应用',"
                + "'submit':'提交',"
                + "'retry':'重试',"
                + "'reload':'重新加载',"
                + "'refresh':'刷新',"
                + "'search':'搜索',"
                + "'search conversations':'搜索对话',"
                + "'filter':'筛选',"
                + "'sort':'排序',"
                + "'files':'文件',"
                + "'file':'文件',"
                + "'folder':'文件夹',"
                + "'folders':'文件夹',"
                + "'workspace':'工作区',"
                + "'workspaces':'工作区',"
                + "'terminal':'终端',"
                + "'console':'控制台',"
                + "'output':'输出',"
                + "'browser':'浏览器',"
                + "'preview':'预览',"
                + "'diff':'差异对比',"
                + "'changes':'更改',"
                + "'review':'审查',"
                + "'accept':'接受',"
                + "'accept all':'全部接受',"
                + "'reject':'拒绝',"
                + "'reject all':'全部拒绝',"
                + "'allow':'允许',"
                + "'allow once':'仅本次允许',"
                + "'always allow':'始终允许',"
                + "'deny':'拒绝',"
                + "'approve':'批准',"
                + "'continue':'继续',"
                + "'proceed':'继续执行',"
                + "'dismiss':'关闭',"
                + "'skip':'跳过',"
                + "'connected':'已连接',"
                + "'connecting':'连接中',"
                + "'connecting...':'正在连接…',"
                + "'disconnected':'已断开',"
                + "'reconnecting':'正在重连',"
                + "'offline':'离线',"
                + "'online':'在线',"
                + "'status':'状态',"
                + "'sign in':'登录',"
                + "'sign out':'退出登录',"
                + "'log in':'登录',"
                + "'log out':'退出登录',"
                + "'account':'账号',"
                + "'profile':'个人资料',"
                + "'upload':'上传',"
                + "'download':'下载',"
                + "'attach':'添加附件',"
                + "'attach file':'添加文件',"
                + "'attachments':'附件',"
                + "'share':'分享',"
                + "'export':'导出',"
                + "'import':'导入',"
                + "'feedback':'反馈',"
                + "'send feedback':'发送反馈',"
                + "'help':'帮助',"
                + "'documentation':'文档',"
                + "'docs':'文档',"
                + "'about':'关于',"
                + "'privacy':'隐私',"
                + "'terms':'条款',"
                + "'learn more':'了解更多',"
                + "'show more':'展开更多',"
                + "'show less':'收起',"
                + "'view all':'查看全部',"
                + "'expand':'展开',"
                + "'collapse':'折叠',"
                + "'back':'返回',"
                + "'next':'下一步',"
                + "'previous':'上一步',"
                + "'ask anything':'随便问点什么…',"
                + "'ask anything...':'随便问点什么…',"
                + "'type a message':'输入消息…',"
                + "'type a message...':'输入消息…',"
                + "'message antigravity':'给 Antigravity 发消息…',"
                + "'enter a prompt':'输入提示词…',"
                + "'loading':'加载中',"
                + "'loading...':'加载中…',"
                + "'no conversations yet':'暂无对话',"
                + "'no results found':'未找到结果',"
                + "'empty':'为空',"
                + "'today':'今天',"
                + "'yesterday':'昨天',"
                + "'just now':'刚刚',"
                + "'now':'刚刚',"
                + "'tools':'工具',"
                + "'agents':'智能体',"
                + "'subagents':'子智能体',"
                + "'tasks':'任务',"
                + "'plan':'计划',"
                + "'steps':'步骤',"
                + "'context':'上下文',"
                + "'memory':'记忆',"
                + "'permissions':'权限',"
                + "'notifications':'通知',"
                + "'enable':'启用',"
                + "'disable':'禁用',"
                + "'enabled':'已启用',"
                + "'disabled':'已禁用',"
                + "'on':'开启',"
                + "'off':'关闭',"
                + "'yes':'是',"
                + "'no':'否',"
                + "'ok':'确定',"
                + "'create':'创建',"
                + "'update':'更新',"
                + "'add':'添加',"
                + "'remote':'远程',"
                + "'devices':'设备',"
                + "'device':'设备'"
                + "};"
                + "var origTextMap=new WeakMap();"
                + "var origPlaceholderMap=new WeakMap();"
                + "var runtimeCache=new Map();"
                + "var pendingSet=new Set();"
                + "var queueTimer=null;"
                + "var observer=null;"
                + "var enabled=" + (initialEnabled ? "true" : "false") + ";"
                + "function isExcludedElement(el){"
                + "while(el&&el.nodeType===1){"
                + "var tag=el.tagName;"
                + "if(tag==='SCRIPT'||tag==='STYLE'||tag==='NOSCRIPT'||tag==='SVG'||tag==='PRE'||tag==='CODE'||tag==='KBD'||tag==='SAMP'||tag==='VAR'||tag==='TEXTAREA'||tag==='INPUT'||tag==='OPTION')return true;"
                + "if(el.isContentEditable)return true;"
                + "if(el.getAttribute('translate')==='no')return true;"
                + "var cls=el.className;"
                + "if(typeof cls==='string'&&(cls.indexOf('notranslate')!==-1||cls.indexOf('monaco-editor')!==-1||cls.indexOf('cm-editor')!==-1))return true;"
                + "try{"
                + "var ff=(window.getComputedStyle(el).fontFamily||'').toLowerCase();"
                + "if(ff.indexOf('mono')!==-1||ff.indexOf('consolas')!==-1||ff.indexOf('menlo')!==-1||ff.indexOf('courier')!==-1||ff.indexOf('fira code')!==-1||ff.indexOf('jetbrains')!==-1)return true;"
                + "}catch(err){}"
                + "el=el.parentElement;"
                + "}"
                + "return false;"
                + "}"
                + "function shouldTranslateString(s){"
                + "if(!s)return false;"
                + "var t=s.trim();"
                + "if(t.length<2||t.length>200)return false;"
                + "if(/[\\u4e00-\\u9fff]/.test(t))return false;"
                + "if(!/[A-Za-z]/.test(t))return false;"
                + "if(/^https?:\\/\\//i.test(t))return false;"
                + "if(/^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$/.test(t))return false;"
                + "if(/^[.~]?[\\\\/][^\\s]*\\.[a-z0-9]{1,8}$/i.test(t))return false;"
                + "if(/^[0-9a-f]{7,64}$/i.test(t))return false;"
                + "if(/^--[a-z0-9-]+$/i.test(t))return false;"
                + "if(/^[a-z0-9][a-z0-9._\\/-]*[._\\/-][a-z0-9._\\/-]+$/i.test(t)&&t.indexOf(' ')===-1)return false;"
                + "if(/^(google|github|gitlab|chrome|android|windows|macos|linux|mcp|api|sdk|cli|ssh|wsl|json|yaml|html|css|pro|flash|ultra|lite|mini|nano|max|neon|preview|beta|alpha|default|\\((high|low|medium|fast|thinking|default)\\))$/i.test(t))return false;"
                + "if(/^(gemini|claude|gpt|chatgpt|openai|anthropic|deepseek|qwen|llama|gemma|mistral|codestral|imagen|veo|genie|lyria|grok|kimi|sonnet|opus|haiku|o[1-9](?:[-\\s]|$)|antigravity)/i.test(t)&&t.length<=80&&!/[.!?]\\s+[A-Z]/.test(t)&&!/^(ask|message|talk to|chat with|welcome to|sign in to|open|connect to)\\b/i.test(t))return false;"
                + "if(t.length<=60&&/\\b(gemini|claude|gpt[-\\s]?\\d|deepseek|qwen|llama|gemma|mistral|sonnet|opus|haiku|imagen|veo|genie|lyria|antigravity)\\b/i.test(t)&&!/^(ask|message|talk to|chat with|welcome to|sign in to|open|connect to)\\b/i.test(t))return false;"
                + "return true;"
                + "}"
                + "function matchLocal(raw){"
                + "var t=raw.trim();"
                + "var low=t.toLowerCase();"
                + "if(DICT[low])return DICT[low];"
                + "var m=t.match(/^(\\d+)\\s*(s|sec|secs|second|seconds)\\s+ago$/i);"
                + "if(m)return m[1]+' 秒前';"
                + "m=t.match(/^(\\d+)\\s*(m|min|mins|minute|minutes)\\s+ago$/i);"
                + "if(m)return m[1]+' 分钟前';"
                + "m=t.match(/^(\\d+)\\s*(h|hr|hrs|hour|hours)\\s+ago$/i);"
                + "if(m)return m[1]+' 小时前';"
                + "m=t.match(/^(\\d+)\\s*(d|day|days)\\s+ago$/i);"
                + "if(m)return m[1]+' 天前';"
                + "m=t.match(/^Thought for\\s+(\\d+)\\s*(s|sec|seconds?)$/i);"
                + "if(m)return '思考了 '+m[1]+' 秒';"
                + "if(runtimeCache.has(t))return runtimeCache.get(t);"
                + "return null;"
                + "}"
                + "function formatWithEdgeSpaces(orig,tr){"
                + "var lead=orig.match(/^\\s*/)[0];"
                + "var trail=orig.match(/\\s*$/)[0];"
                + "return lead+tr+trail;"
                + "}"
                + "function scheduleBatch(){"
                + "if(queueTimer||!enabled||pendingSet.size===0)return;"
                + "queueTimer=setTimeout(function(){"
                + "queueTimer=null;"
                + "if(!enabled||pendingSet.size===0||!window.AndroidTranslateBridge)return;"
                + "var batch=Array.from(pendingSet).slice(0,15);"
                + "for(var i=0;i<batch.length;i++){pendingSet.delete(batch[i]);}"
                + "try{window.AndroidTranslateBridge.translateBatch(JSON.stringify(batch));}catch(e){}"
                + "if(pendingSet.size>0)scheduleBatch();"
                + "},200);"
                + "}"
                + "function processTextNode(node){"
                + "if(!enabled||!node||node.nodeType!==3)return;"
                + "var parent=node.parentElement;"
                + "if(!parent||isExcludedElement(parent))return;"
                + "var cur=node.nodeValue;"
                + "var rec=origTextMap.get(node);"
                + "if(rec&&cur===rec.applied)return;"
                + "var orig=cur;"
                + "if(!shouldTranslateString(orig)){"
                + "if(rec)origTextMap.delete(node);"
                + "return;"
                + "}"
                + "var tr=matchLocal(orig);"
                + "if(tr){"
                + "var out=formatWithEdgeSpaces(orig,tr);"
                + "origTextMap.set(node,{orig:orig,applied:out});"
                + "if(node.nodeValue!==out)node.nodeValue=out;"
                + "}else{"
                + "origTextMap.set(node,{orig:orig,applied:orig});"
                + "var key=orig.trim();"
                + "if(!runtimeCache.has(key)){"
                + "pendingSet.add(key);"
                + "scheduleBatch();"
                + "}"
                + "}"
                + "}"
                + "function processPlaceholder(el){"
                + "if(!enabled||!el||el.nodeType!==1)return;"
                + "var cur=el.getAttribute('placeholder');"
                + "if(!cur)return;"
                + "var rec=origPlaceholderMap.get(el);"
                + "if(rec&&cur===rec.applied)return;"
                + "if(!shouldTranslateString(cur))return;"
                + "var tr=matchLocal(cur);"
                + "if(tr){"
                + "origPlaceholderMap.set(el,{orig:cur,applied:tr});"
                + "el.setAttribute('placeholder',tr);"
                + "}else{"
                + "origPlaceholderMap.set(el,{orig:cur,applied:cur});"
                + "var key=cur.trim();"
                + "if(!runtimeCache.has(key)){"
                + "pendingSet.add(key);"
                + "scheduleBatch();"
                + "}"
                + "}"
                + "}"
                + "function translateTree(root){"
                + "if(!enabled||!root)return;"
                + "if(root.nodeType===3){processTextNode(root);return;}"
                + "if(root.nodeType!==1)return;"
                + "var walker=document.createTreeWalker(root,NodeFilter.SHOW_TEXT,null);"
                + "var n;"
                + "while((n=walker.nextNode())){processTextNode(n);}"
                + "if(root.matches&&root.matches('input[placeholder],textarea[placeholder]')){processPlaceholder(root);}"
                + "var inputs=root.querySelectorAll?root.querySelectorAll('input[placeholder],textarea[placeholder]'):[];"
                + "for(var i=0;i<inputs.length;i++){processPlaceholder(inputs[i]);}"
                + "}"
                + "function restoreTree(root){"
                + "if(!root)return;"
                + "var walker=document.createTreeWalker(root,NodeFilter.SHOW_TEXT,null);"
                + "var n;"
                + "while((n=walker.nextNode())){"
                + "var rec=origTextMap.get(n);"
                + "if(rec){"
                + "if(n.nodeValue===rec.applied&&n.nodeValue!==rec.orig){n.nodeValue=rec.orig;}"
                + "origTextMap.delete(n);"
                + "}"
                + "}"
                + "var inputs=root.querySelectorAll?root.querySelectorAll('input[placeholder],textarea[placeholder]'):[];"
                + "for(var i=0;i<inputs.length;i++){"
                + "var el=inputs[i];"
                + "var prec=origPlaceholderMap.get(el);"
                + "if(prec){"
                + "if(el.getAttribute('placeholder')===prec.applied&&prec.applied!==prec.orig){el.setAttribute('placeholder',prec.orig);}"
                + "origPlaceholderMap.delete(el);"
                + "}"
                + "}"
                + "}"
                + "function startObserver(){"
                + "if(observer||!document.body)return;"
                + "observer=new MutationObserver(function(muts){"
                + "if(!enabled)return;"
                + "for(var i=0;i<muts.length;i++){"
                + "var m=muts[i];"
                + "if(m.type==='characterData'){processTextNode(m.target);}"
                + "else if(m.addedNodes){"
                + "for(var j=0;j<m.addedNodes.length;j++){translateTree(m.addedNodes[j]);}"
                + "}"
                + "}"
                + "});"
                + "observer.observe(document.body,{childList:true,subtree:true,characterData:true});"
                + "}"
                + "function stopObserver(){"
                + "if(observer){observer.disconnect();observer=null;}"
                + "if(queueTimer){clearTimeout(queueTimer);queueTimer=null;}"
                + "pendingSet.clear();"
                + "}"
                + "window.__agTranslator={"
                + "setEnabled:function(flag){"
                + "enabled=!!flag;"
                + "if(enabled){"
                + "if(document.body){translateTree(document.body);startObserver();}"
                + "}else{"
                + "stopObserver();"
                + "if(document.body){restoreTree(document.body);}"
                + "}"
                + "},"
                + "applyBatch:function(map){"
                + "if(!map)return;"
                + "var keys=Object.keys(map);"
                + "for(var i=0;i<keys.length;i++){runtimeCache.set(keys[i],map[keys[i]]);}"
                + "if(enabled&&document.body){"
                + "var walker=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT,null);"
                + "var n;"
                + "while((n=walker.nextNode())){"
                + "var rec=origTextMap.get(n);"
                + "var orig=rec?rec.orig:n.nodeValue;"
                + "if(orig){"
                + "var k=orig.trim();"
                + "if(runtimeCache.has(k)&&(!rec||rec.applied===orig)){"
                + "var out=formatWithEdgeSpaces(orig,runtimeCache.get(k));"
                + "origTextMap.set(n,{orig:orig,applied:out});"
                + "if(n.nodeValue!==out)n.nodeValue=out;"
                + "}"
                + "}"
                + "}"
                + "var inputs=document.body.querySelectorAll('input[placeholder],textarea[placeholder]');"
                + "for(var j=0;j<inputs.length;j++){"
                + "var el=inputs[j];"
                + "var prec=origPlaceholderMap.get(el);"
                + "var pOrig=prec?prec.orig:el.getAttribute('placeholder');"
                + "if(pOrig&&runtimeCache.has(pOrig.trim())){"
                + "var pOut=runtimeCache.get(pOrig.trim());"
                + "origPlaceholderMap.set(el,{orig:pOrig,applied:pOut});"
                + "el.setAttribute('placeholder',pOut);"
                + "}"
                + "}"
                + "}"
                + "}"
                + "};"
                + "if(enabled&&document.body){translateTree(document.body);startObserver();}"
                + "})();";
    }
}
