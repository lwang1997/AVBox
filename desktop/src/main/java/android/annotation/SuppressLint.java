package android.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * SuppressLint 桩：jar 的类上有这个源码级注解。
 *
 * 桌面端不跑 Lint，注解只需存在（保留策略与 Android 一致为 CLASS），
 * 缺失时只会在加载注解时报 NoClassDefFoundError。
 */
@Retention(RetentionPolicy.CLASS)
@Target({
        ElementType.TYPE,
        ElementType.FIELD,
        ElementType.METHOD,
        ElementType.PARAMETER,
        ElementType.CONSTRUCTOR,
        ElementType.LOCAL_VARIABLE,
        ElementType.ANNOTATION_TYPE,
})
public @interface SuppressLint {
    String[] value();
}
