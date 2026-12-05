package com.github.catvod;

/** 桌面端没有手机侧的内置代理服务，保留最小面避免 jar 反射失败。 */
public class Proxy {
    private static int port = 0;

    public static void set(int value) {
        port = value;
    }

    public static int getPort() {
        return port;
    }

    public static String getUrl(boolean local) {
        return "http://127.0.0.1:" + port + "/proxy";
    }
}
