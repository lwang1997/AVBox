package android.app;

import android.content.Context;

import java.io.File;

/** 供动态 jar 的 Init.context() 使用的 Application 桩。 */
public class Application extends Context {
    public Application(File baseDir) {
        super(baseDir);
    }

    public void onCreate() {
    }
}
