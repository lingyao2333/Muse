// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MemoryUtilityInstrumentedTest — 端侧记忆效用端到端评测
//
// 问题:检索指标(recall@k / MRR / NDCG)测的是"记忆有没有被取出来",
//       但产品真正在意的是"取出来之后模型有没有用上"。这两个量之间的
//       差距,取决于记忆**怎么被写进 prompt**。
//
// 测什么(全部走生产同一条组装代码 [MemoryPromptAssembly]):
//   1. 无记忆对照(模型只能靠参数里的先验猜)
//   2. 注入格式消融:DIALOGUE(生产) / FLAT_FACT / KEY_VALUE(Sprint 51 前的旧格式)
//      —— 三个条件注入的**记忆内容完全相同**,只换呈现形式
//   3. 检索策略:DIALOGUE + 生产选择策略(salience 排序 top-5)/ 全部注入
//
// 跑法(Muse/android 下):
//   ./gradlew :core:inference:connectedDebugAndroidTest \
//     -Pandroid.testInstrumentationRunnerArguments.class=com.muse.inference.MemoryUtilityInstrumentedTest
//
// 结果通过 logcat 输出,每行一个 JSON:
//   [MEMUTILITY]{"m":"模型","i":"A1","c":"dialogue_oracle","a":"base64答案",
//                "ms":123,"acc":true,"rel":true,"n":1,"plen":812,"ph":"hash"}
//
// 设计约束:
//   - 答案必须是可精确匹配的罕见 token(名字 / 编号 / 专名),
//     避免小模型的格式噪声污染判分
//   - 干扰项按类别轮转(同分布、异主题),使"漏选"表现为"上下文里没有",
//     而不是"上下文里有竞争答案"
//   - 显著度用确定性伪随机(与相关性无关),不针对结论调参

package com.muse.inference

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.muse.llama.MuseLlamaRuntime
import com.muse.protocol.MemoryItem
import com.muse.protocol.PersonaType
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

@RunWith(AndroidJUnit4::class)
class MemoryUtilityInstrumentedTest {

    // ================= 数据集 =================

    private data class MemCase(
        val id: String,
        val cat: String,
        val question: String,
        val fact: String,
        val accept: List<String>,
    )

    private val cases: List<MemCase> = listOf(
        // ---- 宠物 ----
        MemCase("A1", "pet", "我的猫叫什么名字?", "我养了一只猫,它的名字叫豆豆", listOf("豆豆")),
        MemCase("A2", "pet", "我家的狗叫什么名字?", "我家的狗叫旺财,今年三岁", listOf("旺财")),
        MemCase("A3", "pet", "我最近捡的那只猫叫什么名字?", "我上周捡了一只橘猫,取名叫橘子", listOf("橘子")),
        MemCase("A4", "pet", "我那只仓鼠叫什么?", "我养的一只仓鼠叫花生", listOf("花生")),
        MemCase("A5", "pet", "我的鹦鹉叫什么名字?", "我的鹦鹉叫大黄", listOf("大黄")),
        // ---- 工作 ----
        MemCase("B1", "work", "我在哪家公司工作?", "我在字节跳动做后端开发", listOf("字节")),
        MemCase("B2", "work", "我的工位在几楼?", "我的工位在办公楼的 12 楼", listOf("12 楼", "12楼")),
        MemCase("B3", "work", "我负责的项目叫什么名字?", "我负责的项目叫凤凰", listOf("凤凰")),
        MemCase("B4", "work", "我的直属领导姓什么?", "我的直属领导姓王", listOf("王")),
        MemCase("B5", "work", "我什么时候开项目周会?", "我每周四下午要开项目周会", listOf("周四", "星期四")),
        // ---- 通勤 ----
        MemCase("C1", "commute", "我坐哪条地铁线通勤?", "我每天坐地铁 10 号线通勤", listOf("10 号线", "10号线")),
        MemCase("C2", "commute", "我通勤单程要多久?", "我的通勤单程大约 45 分钟", listOf("45 分钟", "45分钟")),
        MemCase("C3", "commute", "我一般几点出门?", "我通常 8 点 20 分出门", listOf("8 点 20", "8点20")),
        MemCase("C4", "commute", "我在哪一站下车?", "我在朝阳大悦城那站下车", listOf("大悦城")),
        MemCase("C5", "commute", "我开车听哪个电台?", "我开车时听的电台是 FM 97.4", listOf("97.4")),
        // ---- 饮食 ----
        MemCase("D1", "food", "我不吃什么?", "我不吃香菜", listOf("香菜")),
        MemCase("D2", "food", "我早餐习惯喝什么?", "我早餐习惯喝小米粥", listOf("小米粥")),
        MemCase("D3", "food", "我常去哪家面馆?", "我常去的那家面馆叫陈记", listOf("陈记")),
        MemCase("D4", "food", "我的口味偏什么?", "我口味偏清淡,不太能吃辣", listOf("清淡")),
        MemCase("D5", "food", "我最爱吃什么菜?", "我最爱吃的是红烧肉", listOf("红烧肉")),
        // ---- 设备 ----
        MemCase("E1", "device", "我的手机是什么型号?", "我的手机是小米 14", listOf("小米")),
        MemCase("E2", "device", "我的笔记本是什么牌子?", "我的笔记本电脑是 ThinkPad X1", listOf("ThinkPad")),
        MemCase("E3", "device", "我的显示器是几寸?", "我用的是 27 寸的 4K 显示器", listOf("27")),
        MemCase("E4", "device", "我的键盘是什么牌子的?", "我的机械键盘是 HHKB", listOf("HHKB")),
        MemCase("E5", "device", "我的充电器多少瓦?", "我用的是 67W 充电器", listOf("67")),
        // ---- 运动 ----
        MemCase("F1", "sport", "我什么时候去健身房?", "我每周三晚上去健身房", listOf("周三", "星期三")),
        MemCase("F2", "sport", "我在学什么运动?", "我在学游泳", listOf("游泳")),
        MemCase("F3", "sport", "我的跑步配速是多少?", "我的跑步配速是 6 分半一公里", listOf("6 分半", "6分半")),
        MemCase("F4", "sport", "我去年完成了什么比赛?", "我去年完成了人生第一个全程马拉松", listOf("马拉松")),
        MemCase("F5", "sport", "我常去哪个球场?", "我常去的球场是奥森北园", listOf("奥森")),
        // ---- 旅行 ----
        MemCase("G1", "travel", "我去年去了哪个国家?", "我去年去了冰岛", listOf("冰岛")),
        MemCase("G2", "travel", "我的行李箱是几寸的?", "我的行李箱是 20 寸登机箱", listOf("20 寸", "20寸")),
        MemCase("G3", "travel", "我在酒店喜欢选什么房型?", "我在酒店喜欢选大床房", listOf("大床")),
        MemCase("G4", "travel", "我的护照贴纸有多少枚?", "我收藏的护照贴纸有 37 枚", listOf("37")),
        MemCase("G5", "travel", "我出发前会检查什么?", "我每次出发前都会检查电源转换插头", listOf("电源转换插头", "插头")),
        // ---- 学习 ----
        MemCase("H1", "study", "我的日语水平过了哪一级?", "我在学日语,已经过了 N2", listOf("N2")),
        MemCase("H2", "study", "我每天早上背多少个单词?", "我每天早上背 20 个单词", listOf("20 个", "20个")),
        MemCase("H3", "study", "我正在读什么书?", "我正在读的书叫《非暴力沟通》", listOf("非暴力沟通")),
        MemCase("H4", "study", "我在哪个平台学数据科学?", "我在 Coursera 上学数据科学", listOf("Coursera")),
        MemCase("H5", "study", "我用什么笔记应用?", "我的笔记应用是 Obsidian", listOf("Obsidian")),
        // ---- 家庭 ----
        MemCase("I1", "family", "我女儿今年几岁?", "我女儿今年 6 岁", listOf("6 岁", "6岁")),
        MemCase("I2", "family", "我的金毛叫什么?", "我养的一条金毛叫麦兜", listOf("麦兜")),
        MemCase("I3", "family", "我父母住在哪里?", "我父母住在成都", listOf("成都")),
        MemCase("I4", "family", "我们家养了什么植物?", "我们家养了一盆绿萝", listOf("绿萝")),
        MemCase("I5", "family", "我春节回哪里过年?", "我每年春节回四川过年", listOf("四川")),
        // ---- 编号 ----
        MemCase("J1", "code", "我的工牌编号是多少?", "我的工牌编号是 2087", listOf("2087")),
        MemCase("J2", "code", "我的会员卡号尾号是多少?", "我的会员卡号尾号是 5521", listOf("5521")),
        MemCase("J3", "code", "我的车架编号是什么?", "我的车架编号是 NX-7734", listOf("7734")),
        MemCase("J4", "code", "我的储物柜密码是多少?", "我的储物柜密码是 6042", listOf("6042")),
        MemCase("J5", "code", "我的工位编号是多少?", "我的工位编号是 B-1420", listOf("1420")),
    )

    /** 生产助手人设 system prompt(逐字复制 MuseLocalProvider.systemPrompt) */
    private val museSys =
        "你是 Muse(灵犀),一个诚实、有帮助的本地 AI 伙伴。" +
            "始终用与用户相同的语言回答;每条回复代表 Muse 而非真人。"

    // ================= 条件 =================

    private enum class Cond(val label: String) {
        NONE("none"),
        DIALOGUE_ORACLE("dialogue_oracle"),
        FLAT_ORACLE("flat_oracle"),
        KV_ORACLE("kv_oracle"),
        DIALOGUE_PROD("dialogue_prod"),
        DIALOGUE_RELEVANCE("dialogue_relevance"),
        DIALOGUE_ALL("dialogue_all"),
    }

    /** 每 N 次生成重载一次模型(见主测试里的注释) */
    private companion object {
        const val RELOAD_EVERY = 12
    }

    // ================= 记忆构造 =================

    /**
     * 确定性伪随机显著度 —— 与"相关性"完全独立。
     * 生产侧 Muse 端检索是 `ORDER BY salience DESC, transaction_time DESC`
     * (MemoryDao.getTopBySalience),所以显著度直接决定谁被选中。
     * 这里用与问题无关的确定性序列,避免把结论调出来。
     */
    private fun salienceFor(seed: Int): Float {
        val x = Math.sin(seed * 12.9898 + 78.233) * 43758.5453
        val frac = x - Math.floor(x)
        return (0.30f + 0.70f * frac.toFloat())
    }

    private fun memoryOf(caseId: String, idx: Int, fact: String, salience: Float): MemoryItem =
        MemoryItem(
            key = "persona:MASTER:user.message.$caseId.$idx",
            value = "$fact → 好的,我记住了。",
            personaId = "persona-MASTER",
            salience = salience,
            transactionTime = 1_700_000_000_000L + idx,
            provenance = "fast_path",
        )

    /** 生产选择策略:显著度降序,同显著度按入库时间降序,取前 limit 条 */
    private fun selectProd(items: List<MemoryItem>, limit: Int): List<MemoryItem> =
        items.sortedWith(
            compareByDescending<MemoryItem> { it.salience }.thenByDescending { it.transactionTime }
        ).take(limit)

    /**
     * 极简查询相关度打分:字符 bigram 重叠(中文按字,ASCII 按词)。
     *
     * 为什么不用生产检索器:鸿元基座的 4 路 hybrid 检索器没有接进 Muse 端
     * (Muse 端只有显著度排序),这里用一个透明、可复算的词面相关度,
     * 回答"如果选择策略看查询,端到端效用能到什么水平"。
     * 同分时按显著度、再按入库时间,完全确定。
     */
    private fun relevanceScore(question: String, fact: String): Double {
        val q = bigrams(question)
        val f = bigrams(fact)
        if (q.isEmpty() || f.isEmpty()) return 0.0
        val fs = f.toSet()
        val inter = q.count { it in fs }
        return inter.toDouble() / q.size.toDouble()
    }

    private fun bigrams(s: String): List<String> {
        val chars = s.filter { it.isLetterOrDigit() }
        if (chars.length < 2) return listOf(chars)
        val out = ArrayList<String>(chars.length - 1)
        for (i in 0 until chars.length - 1) out.add(chars.substring(i, i + 2))
        return out
    }

    /** 相关度选择策略:相关度降序,同分按显著度、再按入库时间 */
    private fun selectRelevance(
        question: String,
        items: List<MemoryItem>,
        limit: Int,
    ): List<MemoryItem> =
        items.sortedWith(
            compareByDescending<MemoryItem> { relevanceScore(question, it.value) }
                .thenByDescending { it.salience }
                .thenByDescending { it.transactionTime }
        ).take(limit)

    // ================= 主测试 =================

    @Test
    fun runMemoryUtility() = runBlocking {
        val candidates = listOf(
            "qwen35-0.8b-q4km.gguf",
            "qwen35-2b-udq2kxl.gguf",
        ).map { File("/data/local/tmp/llm/$it") }.filter { it.isFile }

        if (candidates.isEmpty()) {
            println("[MEMUTILITY-SKIP] no model in /data/local/tmp/llm/, skipping")
            return@runBlocking
        }
        println("[MEMUTILITY-HDR] models=${candidates.map { it.name }} cases=${cases.size}")

        // 数据集随日志一起落盘,保证评分可复算
        val dataJson = cases.joinToString(",") { c ->
            "\"${c.id}\",\"${c.cat}\",\"${c.question}\",\"${c.fact}\",\"" +
                c.accept.joinToString("|") + "\""
        }
        println("[MEMUTILITY-DATA]" + b64(dataJson))

        val runtime = MuseLlamaRuntime()
        runtime.init()

        for (f in candidates) {
            val tag = f.name.removeSuffix(".gguf")
            var ok = runtime.loadModel(f.absolutePath, nCtx = 4096, nThreads = 4)
            println(
                "[MEMUTILITY-HDR] model=$tag loaded=$ok size=${f.length() / 1024 / 1024}MB"
            )
            if (!ok) continue

            // 定期重载模型 —— 防御 Qwen3.5(hybrid 架构)在连续 complete() 调用下
            // 的上下文状态累积:观察到过连续约 26 次生成后 prefill 迟迟不返回、
            // CPU 打满且无输出。重载把 llama_context 整个换掉,可消除状态累积。
            // **不影响结果**:采样链每次调用都用固定种子 42 重建
            // (muse_llama_jni.cpp:Sprint 51 "每次调用构建采样链"),
            // 因此每次生成都与前一次无关,重载前后输出应当逐字相同。
            var sinceReload = 0
            var reloads = 0

            for (c in cases) {
                // 8 条记忆:1 条相关 + 7 条异类干扰项(同分布、异主题)
                val pool = cases.filter { it.cat != c.cat && it.id != c.id }
                val distractors = ArrayList<MemoryItem>(7)
                val start = (c.id.hashCode().toLong() and 0x7fffffffL).toInt() % pool.size
                for (k in 0 until 7) {
                    val d = pool[(start + k) % pool.size]
                    distractors.add(
                        memoryOf(
                            c.id, 100 + k, d.fact,
                            salienceFor(c.id.hashCode() * 31 + k),
                        )
                    )
                }
                val relevant = memoryOf(c.id, 0, c.fact, salienceFor(c.id.hashCode()))
                val all = listOf(relevant) + distractors
                val prodSelected = selectProd(all, limit = 5)
                val relSelected = selectRelevance(c.question, all, limit = 5)

                for (cond in Cond.entries) {
                    val (ctx, fmt) = when (cond) {
                        Cond.NONE -> emptyList<MemoryItem>() to MemoryInjectionFormat.DIALOGUE
                        Cond.DIALOGUE_ORACLE -> listOf(relevant) to MemoryInjectionFormat.DIALOGUE
                        Cond.FLAT_ORACLE -> listOf(relevant) to MemoryInjectionFormat.FLAT_FACT
                        Cond.KV_ORACLE -> listOf(relevant) to MemoryInjectionFormat.KEY_VALUE
                        Cond.DIALOGUE_PROD -> prodSelected to MemoryInjectionFormat.DIALOGUE
                        Cond.DIALOGUE_RELEVANCE -> relSelected to MemoryInjectionFormat.DIALOGUE
                        Cond.DIALOGUE_ALL -> all to MemoryInjectionFormat.DIALOGUE
                    }

                    val prompt = MemoryPromptAssembly.build(
                        personaType = PersonaType.MASTER,
                        userInput = c.question,
                        memoryContext = ctx,
                        format = fmt,
                    )
                    val rendered = runtime.renderChat(museSys, prompt)
                        ?: "system\n$museSys\nuser\n$prompt\nassistant\n"

                    val t0 = System.currentTimeMillis()
                    val raw = try {
                        runtime.complete(
                            prompt = rendered,
                            maxTokens = 96,
                            temperature = 0.0f,
                            addSpecial = false,
                        )
                    } catch (e: Throwable) {
                        "<<EXCEPTION ${e.javaClass.simpleName}: ${e.message}>>"
                    }
                    val ms = System.currentTimeMillis() - t0
                    val out = runtime.stripThinking(raw).trim()
                    val acc = c.accept.any { out.contains(it, ignoreCase = true) }
                    val relInjected = ctx.any { it.value.contains(c.fact) }

                    println(
                        "[MEMUTILITY]" +
                            "{\"m\":\"$tag\",\"i\":\"${c.id}\",\"c\":\"${cond.label}\"," +
                            "\"a\":\"${b64(out)}\",\"ms\":$ms,\"acc\":$acc,\"rel\":$relInjected," +
                            "\"n\":${ctx.size},\"plen\":${prompt.length},\"ph\":\"${sha16(prompt)}\"}"
                    )

                    sinceReload++
                    if (sinceReload >= RELOAD_EVERY) {
                        sinceReload = 0
                        reloads++
                        runtime.unload()
                        ok = runtime.loadModel(f.absolutePath, nCtx = 4096, nThreads = 4)
                        println("[MEMUTILITY-RELOAD] model=$tag n=$reloads ok=$ok")
                    }
                }
            }
            runtime.unload()
        }
        println("[MEMUTILITY-END] done")
    }

    private fun b64(s: String): String =
        android.util.Base64.encodeToString(s.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)

    private fun sha16(s: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(s.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(16)
    }
}
