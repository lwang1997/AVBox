package com.github.catvod.crawler;

import android.util.Base64;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import okhttp3.FormBody;
import okhttp3.Headers;
import okhttp3.Request;
import okhttp3.RequestBody;

/**
 * 桌面端 SpiderApi：只实现动态 jar 常用的并行请求 / webParse / 日志。
 * 手机侧的代理端口、屏幕方向等依赖 Android 服务，这里返回空值。
 */
public class SpiderApi {

    public String getAddress(boolean local) {
        return "";
    }

    public String getPort() {
        return "";
    }

    public void log(String msg) {
        SpiderDebug.log(msg);
    }

    public int getScreenOrientation() {
        return 0;
    }

    public String multiReq(JsonArray array) {
        ExecutorService executor = null;
        try {
            if (array == null || array.size() == 0) return "";
            executor = Executors.newFixedThreadPool(Math.min(array.size(), 6));
            List<Future<String>> futures = new ArrayList<>();
            for (JsonElement element : array) {
                if (!element.isJsonObject()) continue;
                final JsonObject obj = element.getAsJsonObject();
                futures.add(executor.submit((Callable<String>) () -> request(obj)));
            }
            JsonArray result = new JsonArray();
            for (Future<String> future : futures) result.add(toResult(future.get()));
            return result.toString();
        } catch (Throwable t) {
            return "";
        } finally {
            if (executor != null) executor.shutdown();
        }
    }

    public String webParse(String url, String flag) {
        try {
            if (url == null || url.isEmpty()) return "";
            String encoded = Base64.encodeToString(url.getBytes(StandardCharsets.UTF_8),
                    Base64.DEFAULT | Base64.URL_SAFE | Base64.NO_WRAP);
            return "proxy://go=SuperParse&flag=" + (flag == null ? "" : flag) + "&url=" + encoded;
        } catch (Throwable t) {
            return "";
        }
    }

    private static String request(JsonObject obj) {
        try {
            String url = string(obj, "url");
            if (url.isEmpty()) return "";
            String method = string(obj, "method");
            Headers headers = headers(obj.get("headers"));
            Request.Builder builder = new Request.Builder().url(url).headers(headers);
            if ("POST".equalsIgnoreCase(method)) builder.post(body(obj));
            try (okhttp3.Response response = Spider.client().newCall(builder.build()).execute()) {
                return response.body() == null ? "" : response.body().string();
            }
        } catch (Throwable t) {
            return "";
        }
    }

    private static JsonElement toResult(String text) {
        if (text == null) return new JsonPrimitive("");
        try {
            String trim = text.trim();
            if (trim.startsWith("{") || trim.startsWith("[")) return JsonParser.parseString(trim);
        } catch (Throwable ignored) {
        }
        return new JsonPrimitive(text);
    }

    private static RequestBody body(JsonObject obj) {
        JsonElement data = obj.get("data");
        if (data == null || data.isJsonNull()) return RequestBody.create(new byte[0], null);
        String postType = string(obj, "postType");
        if ("form".equalsIgnoreCase(postType) && data.isJsonObject()) {
            FormBody.Builder builder = new FormBody.Builder();
            for (Map.Entry<String, JsonElement> entry : data.getAsJsonObject().entrySet()) {
                builder.add(entry.getKey(), entry.getValue().getAsString());
            }
            return builder.build();
        }
        String text = data.isJsonPrimitive() ? data.getAsString() : data.toString();
        return RequestBody.create(text.getBytes(StandardCharsets.UTF_8), null);
    }

    private static Headers headers(JsonElement element) {
        try {
            if (element == null || element.isJsonNull() || !element.isJsonObject()) {
                return new Headers.Builder().build();
            }
            Headers.Builder builder = new Headers.Builder();
            for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
                builder.add(entry.getKey(), entry.getValue().getAsString());
            }
            return builder.build();
        } catch (Throwable t) {
            return new Headers.Builder().build();
        }
    }

    private static String string(JsonObject obj, String key) {
        JsonElement element = obj.get(key);
        return element == null || element.isJsonNull() ? "" : element.getAsString();
    }
}
