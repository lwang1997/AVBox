package com.github.catvod.spider;

import java.util.Map;

/** 旧版 jar 的本地代理入口兜底：桌面端没有对应服务，统一返回 null。 */
public class Proxy {
    public static Object[] proxy(Map<String, String> params) {
        return null;
    }
}
