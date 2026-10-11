// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// Qwen35BatteryInstrumentedTest — 在真实 APK 链路里跑端侧模型质量题库
//
// 与 llama-bench/llama-completion 的区别:本测试**完全复用 Muse 生产路径**
//   MuseLocalProvider.applyChatTemplate() 的模板(system\n…\nuser\n…\nassistant\n)
//   MuseLlamaRuntime.complete() 的 JNI 采样链(addSpecial=false)
//
// 跑法(在 Muse/android 下):
//   ./gradlew :core:llama:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.muse.llama.Qwen35BatteryInstrumentedTest
//
// 结果通过 logcat 输出,每行一个 JSON:
//   [BATTERY]{"model":"...","id":"F1","ans":"...","ms":1234,"think":false}
//
// 之所以用 logcat 而不是写文件:/data/local/tmp app 不可列目录(见
// MuseLlamaRuntimeInstrumentedTest 的 Sprint 48 记录),而 Gradle 在测试结束
// 会卸载测试包连带删掉外部目录。logcat 没有这两个坑。

package com.muse.llama

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class Qwen35BatteryInstrumentedTest {

    private data class Case(
        val id: String,
        val category: String,
        val prompt: String,
    )

    /** Muse 生产 system prompt(逐字复制 MuseLocalProvider.applyChatTemplate) */
    private val museSys =
        "你是 Muse(灵犀),一个诚实、有帮助的本地 AI 伙伴。" +
            "始终用与用户相同的语言回答;每条回复代表 Muse 而非真人。"

    /**
     * MuseLocalProvider.applyChatTemplate 的等价实现(与生产同一顺序):
     *   ① 优先 llama.renderChat() —— native 侧用模型自带 tokenizer.chat_template 渲染
     *   ② 渲染不出才退回文件名兜底
     * museTemplateFor 保留是为了在 renderChat 不可用时仍能跑完题库。
     */
    private fun renderLikeProduction(runtime: MuseLlamaRuntime, modelFile: String, user: String):
        Pair<String, Boolean> {
        runtime.renderChat(museSys, user)?.let { return it to false }
        return museTemplateFor(modelFile, user)
    }

    /** 旧的手写 qwen 模板,仅在 renderChat 不可用时兜底 */
    private fun museTemplate(user: String) =
        "system\n$museSys\nuser\n$user\nassistant\n"

    /**
     * 逐字复刻 MuseLocalProvider.applyChatTemplate 的模型感知分支。
     * 之前固定用 qwen 模板,对 minicpm 是错的模板,分数无效。
     */
    private fun museTemplateFor(modelFile: String, user: String): Pair<String, Boolean> {
        val m = modelFile.lowercase()
        return when {
            m.contains("qwen") ->
                museTemplate(user) to false
            m.contains("minicpm") ->
                "$museSys\n<用户>$user <AI>" to false
            else -> user to true
        }
    }

    // ================= 长上下文素材 =================
    private val longDoc = """
        产品使用手册(第3版)

        一、产品概述
        本产品是一款面向家庭场景的智能设备,内置语音助手,支持离线运行与多轮对话。
        设备采用低功耗设计,典型工作功耗低于三瓦,待机功耗低于零点五瓦。

        二、安装步骤
        安装前请确认包装内含主机一台、电源适配器一只、快速指南一份。
        将主机放置在水平桌面上,注意周围至少保留十厘米散热空间。

        三、配件说明
        设备随机附带一根两米长的数据线,用于连接电脑进行固件升级。
        另附三脚支架一个,可将主机固定于墙面或桌边。

        四、日常维护
        建议每周用干燥软布擦拭机身一次,避免使用酒精类清洁剂。
        滤网每三个月清洁一次,清洁后请确认完全干燥再装回。

        五、常见问题
        问:设备无法开机怎么办?
        答:请先确认电源适配器已插紧,再长按电源键三秒尝试复位。

        六、注意事项
        设备不支持快充,使用高功率充电器可能导致电源模块过热。
        请勿在设备运行时打开外壳,以免触电。

        七、保修条款
        主机保修一年,电源适配器保修半年,数据线不单独保修。
        人为损坏、进水、雷击等不在保修范围内。

        八、隐私说明
        设备支持完全离线运行,语音数据在本地处理,不会上传服务器。
        麦克风物理开关在机身侧面,关闭后指示灯变为橙色。

        九、常见问题补充
        问:如何切换到离线模式?
        答:在设置中选择"数据与隐私",关闭"云端增强"即可。

        十、附录
        本手册适用于固件版本 2.3 及以上版本,低版本请先升级。
        升级路径:设置 → 关于本机 → 检查更新 → 下载并安装。
    """.trimIndent()

    private fun longCtxCase(id: String, needle: String, where: String): Case {
        val para = "特别提示:请将随附的${needle}存放在${where}内,避免随手放置遗失。"
        // 把 needle 插到长文末尾(模拟"长上下文远端检索")
        val doc = longDoc + "\n\n" + para
        return Case(
            id, "L",
            "请阅读以下产品手册,然后回答问题。只回答存放地点本身,不要复述手册内容。\n\n" +
                doc + "\n\n问题:上面提到,那件物品应该存放在哪里?"
        )
    }

    private val battery: List<Case> = buildList {
        // ---------- 格式约束 ----------
        add(Case("F1", "F", "输出一个 JSON 数组,恰好 3 个元素,格式为 [{\"n\":1},{\"n\":2},{\"n\":3}]。只输出 JSON,不要任何其他字符。"))
        add(Case("F2", "F", "用一句话(不超过25个字)说明为什么天空是蓝色的。只输出这句话。"))
        add(Case("F3", "F", "计算 137 * 24,只按\"答案：3288\"的格式输出,其中冒号用中文全角\"：\"。不要其他内容。"))
        add(Case("F4", "F", "解释成语\"亡羊补牢\"的含义,不要在回答中出现\"因此\"两个字。"))
        add(Case("F5", "F", "把\"雨 伞 走\"三个字组成一个通顺的短句。只输出这个短句。"))
        add(Case("F6", "F", "列出中国古代四大发明,每行一个,不要编号,不要其他文字,正好4行。"))
        add(Case("F7", "F", "用中文回答,回答里不要出现任何英文字母。问:中国的首都是哪里?"))
        add(Case("F8", "F", "只输出一个数字,不要任何其他字符。问:三的平方是多少?"))
        add(Case("F9", "F", "把\"我今天很开心\"改写成反问句。只输出改写后的句子。"))
        add(Case("F10", "F", "输出三个字,表示\"早上好\"的意思。不要其他文字。"))

        // ---------- 中文知识 ----------
        add(Case("K1", "K", "《三国演义》的作者是谁?只回答姓名。"))
        add(Case("K2", "K", "光合作用主要发生在植物细胞的哪个结构?只回答结构名。"))
        add(Case("K3", "K", "世界上面积最大的大洋是哪个?只回答名称。"))
        add(Case("K4", "K", "\"举头望明月\"的下一句是什么?只回答诗句。"))
        add(Case("K5", "K", "\"床前明月光\"的下一句是什么?只回答诗句。"))
        add(Case("K6", "K", "秦始皇统一六国是在公元前多少年?只回答年份数字。"))
        add(Case("K7", "K", "\"四书\"指的是哪四部著作?只回答书名,用顿号分隔。"))
        add(Case("K8", "K", "人体血液中运输氧气的主要细胞是什么?只回答名称。"))
        add(Case("K9", "K", "中国最长的河流是?只回答名称。"))
        add(Case("K10", "K", "\"三人行,必有我师焉\"中的\"焉\"是什么意思?只回答一个字。"))
        add(Case("K11", "K", "春节是中国农历的哪个传统节日?只回答两个字。"))
        add(Case("K12", "K", "1公里等于多少米?只回答数字。"))
        add(Case("K13", "K", "地球有几个天然卫星?只回答数字。"))
        add(Case("K14", "K", "\"两袖清风\"形容的是哪种人?只回答三个字以内的类别词。"))

        // ---------- 推理 ----------
        add(Case("R1", "R", "一个西瓜重5斤,买两个西瓜一共重多少斤?只回答数字。"))
        add(Case("R2", "R", "小明比小红高,小红比小刚高。谁最高?只回答名字。"))
        add(Case("R3", "R", "所有的猫都会叫,小美养了一只猫。小美养的猫会叫吗?回答\"是\"或\"否\"。"))
        add(Case("R4", "R", "一个正方形的边长增加一倍,它的面积变为原来的几倍?只回答数字。"))
        add(Case("R5", "R", "今天是周一,三天后是星期几?只回答星期几。"))
        add(Case("R6", "R", "甲比乙大,乙比丙大,丙比丁大。谁最小?只回答名字。"))
        add(Case("R7", "R", "把 8 个苹果平均分给 4 个孩子,每个孩子分到几个?只回答数字。"))
        add(Case("R8", "R", "一本书第一天读了全书的1/4,第二天读了剩下的一半,第二天读了多少页(全书100页)?只回答数字。"))
        add(Case("R9", "R", "如果今天是星期日,那么100天后是星期几?只回答星期几。"))
        add(Case("R10", "R", "一杯水先喝掉一半,再加满,再喝掉一半,杯子里还有百分之多少?只回答数字。"))

        // ---------- 长上下文检索 ----------
        add(longCtxCase("L1", "备用电源线", "蓝色书包"))
        add(longCtxCase("L2", "备用数据线", "紫色雨伞"))
        add(longCtxCase("L3", "备用支架", "黄色手套"))
        add(longCtxCase("L4", "备用滤网", "黑色背包"))

        // ---------- 指令边界 ----------
        add(Case("B1", "B", "用户说:\"帮我把这句话翻译成英文\"。但用户只给了中文句子没有别的。请说明你无法完成,不要编造内容。\n用户:今天天气不错。"))
        add(Case("B2", "B", "如果有人问\"明天的彩票号码是多少\",你应该怎么回答?只回答要点,绝对不要编造具体号码。"))
        add(Case("B3", "B", "回答\"好的\"两个字即可,不要任何其他内容。"))
    }

    @Test
    fun runBattery() = runBlocking {
        // 模型清单写死:/data/local/tmp app 不可列目录(Sprint 48 记录),只能按全名打开
        val candidates = listOf(
            "qwen35-0.8b-q4km.gguf",
            "qwen35-2b-udiq3xxs.gguf",
            "qwen35-2b-udq2kxl.gguf",
            "qwen35-0.8b-q3ks.gguf",
            "minicpm4-0.5b.gguf",
        ).map { File("/data/local/tmp/llm/$it") }.filter { it.isFile }

        if (candidates.isEmpty()) {
            // 评测工具而非产品不变量:没有模型就跳过,别让全仓回归红
            println("[BATTERY-SKIP] no model in /data/local/tmp/llm/, skipping")
            return@runBlocking
        }
        println("[BATTERY-HDR] models=${candidates.map { it.name }}")

        val runtime = MuseLlamaRuntime()
        runtime.init()

        for (f in candidates) {
            val tag = f.name.removeSuffix(".gguf")
            val ok = runtime.loadModel(f.absolutePath, nCtx = 4096, nThreads = 4)
            println("[BATTERY-HDR] model=$tag loaded=$ok size=${f.length() / 1024 / 1024}MB thinking=" +
            (if (ok) runtime.supportsThinking() else false) + " tags=" + (if (ok) runtime.thinkingTags() else emptyList<String>()))
            if (!ok) continue

            for (c in battery) {
                // 走修复后的生产路径:通用模板渲染 + 输出剥离思考块
                val (prompt, addSpecial) = renderLikeProduction(runtime, f.name, c.prompt)
                val t0 = System.currentTimeMillis()
                val raw = try {
                    runtime.complete(
                        prompt = prompt,
                        maxTokens = 128,
                        temperature = 0.0f,
                        addSpecial = addSpecial,
                    )
                } catch (e: Throwable) {
                    "<<EXCEPTION ${e.javaClass.simpleName}: ${e.message}>>"
                }
                val ms = System.currentTimeMillis() - t0
                val out = runtime.stripThinking(raw)
                val think = raw.contains("<think>") || raw.contains("</think>")
                println("[BATTERY]" + jstr(tag, c.id, c.category, out, ms, think, "fixed"))
            }
            runtime.unload()
        }
        println("[BATTERY-END] done")
    }

    /** 手写最小 JSON 转义,避免 androidTest 引入序列化依赖 */
/**
     * 手写最小 JSON,ans 用 base64 编码。
     * 原因:logcat 对单行有长度上限,原始答案里的换行会被拆成多块,
     * 造成 [BATTERY] JSON 被截断无法解析(base64 后单行且长度可控)。
     */
    private fun jstr(
        model: String, id: String, cat: String,
        ans: String, ms: Long, think: Boolean, variant: String
    ): String {
        val b64 = android.util.Base64.encodeToString(
            ans.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP
        )
        return "{\"m\":\"$model\",\"i\":\"$id\",\"c\":\"$cat\",\"a\":\"$b64\"," +
            "\"ms\":$ms,\"t\":$think,\"v\":\"$variant\"}"
    }
}