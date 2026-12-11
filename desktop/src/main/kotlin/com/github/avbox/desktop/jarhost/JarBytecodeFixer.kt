package com.github.avbox.desktop.jarhost

import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.tree.AbstractInsnNode
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.MethodInsnNode
import org.objectweb.asm.tree.MethodNode
import org.objectweb.asm.tree.TypeInsnNode
import org.objectweb.asm.tree.analysis.Analyzer
import org.objectweb.asm.tree.analysis.SourceInterpreter
import org.objectweb.asm.tree.analysis.SourceValue

/**
 * dex2jar 转译缺陷的定点修补。
 *
 * 「merge 系」（`com.github.catvod.spider.merge.*`）混淆器会把局部变量类型擦成 `Object`，
 * dex2jar 因此把 `new c.c()` 写成 `new java.lang.Object()`：
 *
 * ```
 * new java/lang/Object ; dup ; invokespecial Object.<init>()V ; astore_1
 * ... ; aload_1 ; invokevirtual c/c.z(Ljava/util/List;)V
 * ```
 *
 * 这种类文件（major=50，没有 StackMapTable）能正常加载，但要**跑到**那一行才炸：
 * `Receiver class java.lang.Object does not define ... void z(java.util.List) of class c.c`
 * —— 天堂/橘汁/华谊/苹果（csp_AppDrama）分类列表全空就是这个原因。
 *
 * 修法：ASM 做一次数据流分析，凡是「invokevirtual 的接收者来自 `new java/lang/Object()`」
 * 就把那条 NEW 与它的 `<init>` 一起改成被调用方自己的类。版本 50 的类没有栈帧表，
 * 改完仍是合法字节码，不需要重算 frames。分析失败或规则不命中时原样返回。
 */
internal object JarBytecodeFixer {

    private const val OBJECT = "java/lang/Object"

    fun fix(name: String, bytes: ByteArray): ByteArray {
        if (bytes.size < 12) return bytes
        if (System.getenv("AVBOX_NO_D2J_FIX") == "1") return bytes
        // 只处理老版本类文件：major<=50 时 JVM 按类型推断验证，改 NEW 类型不需要重算栈帧
        val major = ((bytes[6].toInt() and 0xFF) shl 8) or (bytes[7].toInt() and 0xFF)
        if (major > 50) return bytes
        return try {
            val fixed = rewire(bytes)
            if (fixed !== bytes) {
                com.github.avbox.osc.util.AppLog.i("JarFixer: 修正 d2j 转译缺陷 " + name)
            }
            if (System.getenv("AVBOX_D2J_DEBUG") == "1") {
                println("[JarFixer] $name size=${bytes.size} -> ${fixed.size} changed=${fixed !== bytes}")
            }
            fixed
        } catch (t: Throwable) {
            if (System.getenv("AVBOX_D2J_DEBUG") == "1") {
                println("[JarFixer] skip $name: " + t.stackTraceToString().take(600))
            }
            com.github.avbox.osc.util.AppLog.d(
                "JarFixer",
                "skip " + name + ": " + t.javaClass.simpleName + ":" + t.message,
            )
            bytes
        }
    }

    private fun rewire(bytes: ByteArray): ByteArray {
        val node = ClassNode()
        ClassReader(bytes).accept(node, 0)
        var changed = false
        if (rewireSuperCalls(node)) changed = true
        if (rewireJsonGetString(node)) changed = true
        for (method in node.methods) {
            if (method.instructions.size() == 0) continue
            if (!hasNewObject(method)) continue
            val frames = try {
                Analyzer(SourceInterpreter()).analyze(node.name, method)
            } catch (t: Throwable) {
                continue
            }
            // 记录需要改写的 `Object.<init>` 指令，稍后连同它的 NEW 一起换成目标类
            val rewrites = HashMap<AbstractInsnNode, String>()
            for (insn in method.instructions) {
                if (insn !is MethodInsnNode || insn.opcode != Opcodes.INVOKEVIRTUAL) continue
                val owner = insn.owner
                // 只认 jar 自己的类；java/javax/android 等标准 class 的 Object 接收者是正常写法
                if (!owner.startsWith("com/github/catvod/")) continue
                val index = method.instructions.indexOf(insn)
                val frame = frames[index] ?: continue
                val argc = Type.getArgumentTypes(insn.desc).size
                if (frame.stackSize <= argc) continue
                val receiver = frame.getStack(frame.stackSize - 1 - argc) as? SourceValue ?: continue
                trace(method, frames, receiver, index, rewrites, owner, 0)
            }
            for ((target, owner) in rewrites) {
                when (target) {
                    is TypeInsnNode -> {
                        target.desc = owner
                        // 未初始化引用（`new Object; dup; invokespecial Object.<init>` 直接接调用）：
                        // NEW 改了类型，紧跟着的 `<init>` 也必须一起改，否则 VerifyError
                        findInitAfter(method, target)?.owner = owner
                    }
                    is MethodInsnNode -> {
                        val newInsn = findNewBefore(method, target) ?: continue
                        newInsn.desc = owner
                        target.owner = owner
                    }
                }
            }
            if (rewrites.isNotEmpty()) {
                changed = true
                if (System.getenv("AVBOX_D2J_DEBUG") == "1") {
                    println(
                        "[JarFixer] " + node.name + "." + method.name + " rewrites=" + rewrites.size + " " +
                            rewrites.entries.joinToString { (k, v) -> k.javaClass.simpleName + "@" + method.instructions.indexOf(k) + "->" + v },
                    )
                }
            }
        }
        if (!changed) return bytes
        val writer = ClassWriter(0)
        node.accept(writer)
        return writer.toByteArray()
    }

    /**
     * d2j 的第二个转译缺陷：把 `invoke-super` 写成了**指向自己**的 `invokespecial`。
     *
     * ```
     * Pan.init(Context, String) { ... invokespecial Pan.init(...) ... }   // 应为 super.init(...)
     * ```
     *
     * 结果一进 `init` 就无限递归 → `StackOverflowError`（搬运/爱盼/移动/即刻/双星/卡卡/觅盘/盘搜/
     * 酷乐/百酷/趣盘 这 11 个源全卡在这一步）。d2j 只有在父类方法不在「同一轮翻译的类集合」里时
     * 才会这样退化，所以我们无法靠类名判断，只能按字节码模式修：
     * `invokespecial` 的 owner 等价于当前类、且不是 `<init>/<clinit>`，就说明它本来是一次
     * `super.xxx()` —— 改成 `node.superName`。
     *
     * 逆向保护：dex 的 `invoke-direct` 对应**私有方法**调用，d2j 也会写成 owner=自己 的
     * `invokespecial`，这类必须保留（当前类里同名同签名的方法带 ACC_PRIVATE 就跳过）。
     */
    private fun rewireSuperCalls(node: ClassNode): Boolean {
        val superName = node.superName ?: return false
        if (superName == OBJECT) return false
        var changed = false
        for (method in node.methods) {
            for (insn in method.instructions) {
                if (insn !is MethodInsnNode || insn.opcode != Opcodes.INVOKESPECIAL) continue
                if (insn.owner != node.name) continue
                if (insn.name.startsWith("<")) continue
                if (isPrivate(node, insn.name, insn.desc)) continue
                insn.owner = superName
                changed = true
            }
        }
        if (changed) {
            com.github.avbox.osc.util.AppLog.i("JarFixer: 修正 d2j super 调用退化成自递归 " + node.name)
        }
        return changed
    }

    /**
     * 第三类修补：把 jar 里的 `org.json.*.getString` 改成 [JsonCompat.getString]。
     *
     * Android 的 org.json 会把数字/布尔转成字符串，Maven 的 org.json:json 严格版抛
     * `JSONObject["aid"] is not a string (class java.lang.Integer : ...)`；分类不读该字段
     * 所以能加载，详情页一读就炸（csp_BiliYS.detail 的 aid 就是 Integer）。
     *
     * 改成 `invokestatic JsonCompat.getString(X, key)` 时栈布局与原来的 `invokevirtual`
     * 完全一致（接收者和参数顺序不变），因此 major=50 的无栈帧类也不需要重算 frames。
     */
    private fun rewireJsonGetString(node: ClassNode): Boolean {
        var changed = false
        for (method in node.methods) {
            for (insn in method.instructions) {
                if (insn !is MethodInsnNode || insn.opcode != Opcodes.INVOKEVIRTUAL) continue
                val newDesc = when {
                    insn.owner == "org/json/JSONObject" && insn.name == "getString" &&
                        insn.desc == "(Ljava/lang/String;)Ljava/lang/String;" ->
                        "(Lorg/json/JSONObject;Ljava/lang/String;)Ljava/lang/String;"
                    insn.owner == "org/json/JSONArray" && insn.name == "getString" &&
                        insn.desc == "(I)Ljava/lang/String;" ->
                        "(Lorg/json/JSONArray;I)Ljava/lang/String;"
                    else -> continue
                }
                insn.opcode = Opcodes.INVOKESTATIC
                insn.owner = "com/github/avbox/desktop/jarhost/JsonCompat"
                insn.name = "getString"
                insn.desc = newDesc
                insn.itf = false
                changed = true
            }
        }
        if (changed) {
            com.github.avbox.osc.util.AppLog.i("JarFixer: 宽松化 org.json.getString " + node.name)
        }
        return changed
    }

    private fun isPrivate(node: ClassNode, name: String, desc: String): Boolean {
        for (m in node.methods) {
            if (m.name == name && m.desc == desc) {
                return (m.access and Opcodes.ACC_PRIVATE) != 0
            }
        }
        return false
    }

    /**
     * 沿 SourceValue 往上追「这个接收者是不是 `new Object()` 造出来的」。
     *
     * SourceInterpreter 的 `copyOperation` 会把 ALOAD 记成来源（而不是原来的 NEW），
     * 所以遇到 VarInsnNode 要回查它执行前的栈帧局部变量，继续追。
     */
    private fun trace(
        method: MethodNode,
        frames: Array<org.objectweb.asm.tree.analysis.Frame<SourceValue>?>,
        value: SourceValue,
        atIndex: Int,
        rewrites: MutableMap<AbstractInsnNode, String>,
        owner: String,
        depth: Int,
    ) {
        if (depth > 6) return
        for (source in value.insns) {
            when {
                source is MethodInsnNode && source.owner == OBJECT && source.name == "<init>" ->
                    rewrites[source] = owner
                source is TypeInsnNode && source.opcode == Opcodes.NEW && source.desc == OBJECT ->
                    rewrites[source] = owner
                // `new; dup; invokespecial` 里 DUP 会成为来源，继续追它下面那个值
                source is org.objectweb.asm.tree.InsnNode && source.opcode == Opcodes.DUP -> {
                    val index = method.instructions.indexOf(source)
                    val frame = frames.getOrNull(index) ?: continue
                    if (frame.stackSize == 0) continue
                    trace(method, frames, frame.getStack(frame.stackSize - 1), index, rewrites, owner, depth + 1)
                }
                source is org.objectweb.asm.tree.VarInsnNode &&
                    (source.opcode == Opcodes.ALOAD || source.opcode == Opcodes.ASTORE) -> {
                    val index = method.instructions.indexOf(source)
                    val frame = frames.getOrNull(index) ?: continue
                    // frames[i] 是「执行第 i 条之前」的帧：
                    // ALOAD 要问「这个局部变量当时是什么」，ASTORE 要问「当时栈顶存进去的是什么」
                    val next = if (source.opcode == Opcodes.ALOAD) {
                        frame.getLocal(source.`var`)
                    } else {
                        if (frame.stackSize == 0) null else frame.getStack(frame.stackSize - 1)
                    } ?: continue
                    trace(method, frames, next, index, rewrites, owner, depth + 1)
                }
            }
        }
    }

    /** `new; dup; invokespecial <init>` 三元组：从 `<init>` 往前找最近的 NEW（跳过 DUP/标签/行号）。 */
    private fun findNewBefore(method: MethodNode, init: AbstractInsnNode): TypeInsnNode? {
        var cursor: AbstractInsnNode? = init.previous
        var guard = 0
        while (cursor != null && guard < 8) {
            when {
                cursor is TypeInsnNode && cursor.opcode == Opcodes.NEW && cursor.desc == OBJECT -> return cursor
                cursor.opcode == Opcodes.DUP || cursor is org.objectweb.asm.tree.LabelNode ||
                    cursor is org.objectweb.asm.tree.LineNumberNode ||
                    cursor is org.objectweb.asm.tree.FrameNode -> Unit
                else -> return null
            }
            cursor = cursor.previous
            guard++
        }
        return null
    }

    /** 从 NEW 往后找它的 `<init>`（跳过 DUP、标签、行号、栈帧）。 */
    private fun findInitAfter(method: MethodNode, newInsn: AbstractInsnNode): MethodInsnNode? {
        var cursor: AbstractInsnNode? = newInsn.next
        var guard = 0
        while (cursor != null && guard < 8) {
            when {
                cursor is MethodInsnNode && cursor.opcode == Opcodes.INVOKESPECIAL &&
                    cursor.name == "<init>" && cursor.owner == OBJECT -> return cursor
                cursor.opcode == Opcodes.DUP || cursor is org.objectweb.asm.tree.LabelNode ||
                    cursor is org.objectweb.asm.tree.LineNumberNode ||
                    cursor is org.objectweb.asm.tree.FrameNode -> Unit
                else -> return null
            }
            cursor = cursor.next
            guard++
        }
        return null
    }

    private fun hasNewObject(method: MethodNode): Boolean {
        for (insn in method.instructions) {
            if (insn is TypeInsnNode && insn.opcode == Opcodes.NEW && insn.desc == OBJECT) return true
        }
        return false
    }
}
