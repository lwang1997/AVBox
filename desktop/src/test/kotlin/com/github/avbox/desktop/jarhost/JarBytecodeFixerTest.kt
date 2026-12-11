package com.github.avbox.desktop.jarhost

import org.json.JSONObject
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * [JarBytecodeFixer] 的回归测试：用 ASM 现场造出 d2j 的两个典型坏形态（major=50），
 * 而不是依赖仓库外的真实 jar 夹具。
 *
 * 1. `invoke-super` 退化成自递归 → `StackOverflowError`（搬运/爱盼/移动…那 11 个源）
 * 2. `new Object` 后直接 `invokevirtual` 到具体类 → `IncompatibleClassChangeError`
 *    （天堂/橘汁/华谊/苹果 csp_AppDrama 的分类全空）
 */
class JarBytecodeFixerTest {

    @Test
    fun fixesSelfSuperCallRecursion() {
        val parent = classOf("com/github/catvod/spider/Parent", "java/lang/Object") { cw ->
            cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "count", "I", null, null).visitEnd()
            cw.visitMethod(Opcodes.ACC_PUBLIC, "init", "()V", null, null).apply {
                visitCode()
                visitFieldInsn(Opcodes.GETSTATIC, "com/github/catvod/spider/Parent", "count", "I")
                visitInsn(Opcodes.ICONST_1)
                visitInsn(Opcodes.IADD)
                visitFieldInsn(Opcodes.PUTSTATIC, "com/github/catvod/spider/Parent", "count", "I")
                visitInsn(Opcodes.RETURN)
                visitMaxs(2, 1)
                visitEnd()
            }
        }
        // 坏形态：Child.init 里的「super.init()」被 d2j 写成了 owner=Child 的 invokespecial
        val child = classOf("com/github/catvod/spider/Child", "com/github/catvod/spider/Parent") { cw ->
            cw.visitMethod(Opcodes.ACC_PUBLIC, "init", "()V", null, null).apply {
                visitCode()
                visitVarInsn(Opcodes.ALOAD, 0)
                visitMethodInsn(Opcodes.INVOKESPECIAL, "com/github/catvod/spider/Child", "init", "()V", false)
                visitInsn(Opcodes.RETURN)
                visitMaxs(1, 1)
                visitEnd()
            }
        }
        // 先确认坏形态真的会炸（否则这个测试就没有意义）
        val broken = runCatching {
            val loader = MapLoader(
                mapOf(
                    "com/github/catvod/spider/Parent" to parent,
                    "com/github/catvod/spider/Child" to child,
                ),
            )
            val instance = loader.loadClass("com.github.catvod.spider.Child").getDeclaredConstructor().newInstance()
            instance.javaClass.getMethod("init").invoke(instance)
        }
        println("[JarFixerTest] 未修补: " + (broken.exceptionOrNull()?.javaClass?.name ?: "居然没炸"))
        assertTrue(broken.isFailure, "未修补的自递归应当抛 StackOverflowError")

        val fixed = JarBytecodeFixer.fix("com.github.catvod.spider.Child", child)
        assertTrue(!fixed.contentEquals(child), "修补器应改写字节码")

        val loader = MapLoader(
            mapOf("com/github/catvod/spider/Parent" to parent, "com/github/catvod/spider/Child" to fixed),
        )
        val instance = loader.loadClass("com.github.catvod.spider.Child").getDeclaredConstructor().newInstance()
        instance.javaClass.getMethod("init").invoke(instance)
        val count = loader.loadClass("com.github.catvod.spider.Parent").getField("count").getInt(null)
        assertEquals(1, count, "修补后应只调用一次父类 init，不再自递归")
    }

    @Test
    fun fixesNewObjectReceiver() {
        val target = classOf("com/github/catvod/spider/Target", "java/lang/Object") { cw ->
            cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "hit", "I", null, null).visitEnd()
            cw.visitMethod(Opcodes.ACC_PUBLIC, "z", "(Ljava/util/List;)V", null, null).apply {
                visitCode()
                visitFieldInsn(Opcodes.GETSTATIC, "com/github/catvod/spider/Target", "hit", "I")
                visitInsn(Opcodes.ICONST_1)
                visitInsn(Opcodes.IADD)
                visitFieldInsn(Opcodes.PUTSTATIC, "com/github/catvod/spider/Target", "hit", "I")
                visitInsn(Opcodes.RETURN)
                visitMaxs(2, 2)
                visitEnd()
            }
        }
        // 坏形态：new java/lang/Object + invokevirtual Target.z(List)
        val bad = classOf("com/github/catvod/spider/Bad", "java/lang/Object") { cw ->
            cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "run", "()V", null, null).apply {
                visitCode()
                visitTypeInsn(Opcodes.NEW, "java/lang/Object")
                visitInsn(Opcodes.DUP)
                visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false)
                visitInsn(Opcodes.ACONST_NULL)
                visitMethodInsn(
                    Opcodes.INVOKEVIRTUAL,
                    "com/github/catvod/spider/Target",
                    "z",
                    "(Ljava/util/List;)V",
                    false,
                )
                visitInsn(Opcodes.RETURN)
                visitMaxs(3, 0)
                visitEnd()
            }
        }
        val fixed = JarBytecodeFixer.fix("com.github.catvod.spider.Bad", bad)
        assertTrue(!fixed.contentEquals(bad), "修补器应把 NEW Object 换成目标类")

        val loader = MapLoader(
            mapOf("com/github/catvod/spider/Target" to target, "com/github/catvod/spider/Bad" to fixed),
        )
        loader.loadClass("com.github.catvod.spider.Bad").getMethod("run").invoke(null)
        assertEquals(1, loader.loadClass("com.github.catvod.spider.Target").getField("hit").getInt(null))
    }

    /**
     * 第三类修补：jar 里的 `getString("aid")` 读到数字时，Android 版 org.json 会转字符串，
     * Maven 严格版抛 JSONException（哔哩视频详情页打不开）。修补后应返回 "641107054"。
     */
    @Test
    fun rewritesStrictJsonGetStringToAndroidSemantics() {
        val user = classOf("com/github/catvod/spider/JsonUser", "java/lang/Object") { cw ->
            cw.visitMethod(
                Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC,
                "read",
                "(Lorg/json/JSONObject;)Ljava/lang/String;",
                null,
                null,
            ).apply {
                visitCode()
                visitVarInsn(Opcodes.ALOAD, 0)
                visitLdcInsn("aid")
                visitMethodInsn(
                    Opcodes.INVOKEVIRTUAL,
                    "org/json/JSONObject",
                    "getString",
                    "(Ljava/lang/String;)Ljava/lang/String;",
                    false,
                )
                visitInsn(Opcodes.ARETURN)
                visitMaxs(2, 1)
                visitEnd()
            }
        }
        val obj = JSONObject("{\"aid\":641107054}")
        val broken = runCatching {
            MapLoader(mapOf("com/github/catvod/spider/JsonUser" to user))
                .loadClass("com.github.catvod.spider.JsonUser")
                .getMethod("read", JSONObject::class.java)
                .invoke(null, obj)
        }
        println("[JarFixerTest] 未修补: " + (broken.exceptionOrNull()?.cause?.javaClass?.name ?: "居然没炸"))
        assertTrue(broken.isFailure, "严格 org.json 的 getString 读数字应当抛异常")

        val fixed = JarBytecodeFixer.fix("com.github.catvod.spider.JsonUser", user)
        assertTrue(!fixed.contentEquals(user), "修补器应改写 getString 调用")
        val result = MapLoader(mapOf("com/github/catvod/spider/JsonUser" to fixed))
            .loadClass("com.github.catvod.spider.JsonUser")
            .getMethod("read", JSONObject::class.java)
            .invoke(null, obj) as String
        assertEquals("641107054", result, "修补后数字应按 Android 语义转成字符串")
    }

    /** 造一个 major=50（无 StackMapTable）的类，顺带补上默认构造器。 */
    private fun classOf(
        name: String,
        superName: String,
        build: (ClassWriter) -> Unit,
    ): ByteArray {
        val cw = ClassWriter(ClassWriter.COMPUTE_MAXS)
        cw.visit(Opcodes.V1_6, Opcodes.ACC_PUBLIC or Opcodes.ACC_SUPER, name, null, superName, null)
        cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null).apply {
            visitCode()
            visitVarInsn(Opcodes.ALOAD, 0)
            visitMethodInsn(Opcodes.INVOKESPECIAL, superName, "<init>", "()V", false)
            visitInsn(Opcodes.RETURN)
            visitMaxs(1, 1)
            visitEnd()
        }
        build(cw)
        cw.visitEnd()
        return cw.toByteArray()
    }

    private class MapLoader(private val classes: Map<String, ByteArray>) : ClassLoader(MapLoader::class.java.classLoader) {
        override fun findClass(name: String): Class<*> {
            val internal = name.replace('.', '/')
            val bytes = classes[internal] ?: throw ClassNotFoundException(name)
            // defineClass 只认点号分隔的二进制名，字节码里的 this_class 仍是斜杠形式
            return defineClass(name, bytes, 0, bytes.size)
        }
    }
}
