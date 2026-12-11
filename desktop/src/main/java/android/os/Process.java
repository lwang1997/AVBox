package android.os;

/** Process 桩：jar 用它取 pid/uid 拼请求参数，桌面端映射到当前 JVM 进程。 */
public class Process {

    public static int myPid() {
        return (int) ProcessHandle.current().pid();
    }

    public static int myTid() {
        return (int) Thread.currentThread().getId();
    }

    /** 桌面端无 uid 概念，固定给 10000（Android 首个应用 uid）。 */
    public static int myUid() {
        return 10000;
    }

    public static int getUidForPid(int pid) {
        return 10000;
    }

    public static void killProcess(int pid) {
    }
}
