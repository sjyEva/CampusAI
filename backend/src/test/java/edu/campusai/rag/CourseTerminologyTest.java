package edu.campusai.rag;

import java.util.List;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

/** New, self-authored pairs. Keep the fixed 40-question corpus unchanged. */
class CourseTerminologyTest {
    private final Bm25Engine engine = new Bm25Engine(0.5);

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "CPU | 中央处理器 | 寄存器",
            "GPU | 图形处理器 | 显存",
            "ALU | 算术逻辑单元 | 加法",
            "MMU | 内存管理单元 | 页表",
            "RAM | 随机存取存储器 | 读写",
            "ROM | 只读存储器 | 固件",
            "DBMS | 数据库管理系统 | 事务",
            "UML | 统一建模语言 | 类图",
            "SRS | 软件需求规格说明书 | 验收",
            "RAG | 检索增强生成 | 引用",
            "DFD | 数据流图 | 命名",
            "OOA | 面向对象分析 | 实例"
    })
    void abbreviationsAndFullNamesWorkBothWays(String acronym, String full, String topic) {
        var strict = new Bm25Engine(1);
        assertThat(strict.search(List.of(doc("target", full + topic)), acronym + " " + topic, 3))
                .extracting(Bm25Engine.Hit::id).containsExactly("target");
        assertThat(strict.search(List.of(doc("target", acronym + " " + topic)), full + topic, 3))
                .extracting(Bm25Engine.Hit::id).containsExactly("target");
        assertThat(engine.search(List.of(doc("version", acronym + "2 " + topic)), full + topic, 3))
                .isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "CPU 寄存器 | CPU-Z 可显示寄存器信息。",
            "中央处理器 | CPU‑Z 硬件信息工具。",
            "GPU 显存 | GPU-Z 检测显存容量。",
            "CPU 寄存器 | VCPU 寄存器。",
            "GPU 显存 | GPU2 显存。",
            "CPU 寄存器 | CPU2 寄存器。",
            "CPU2 缓存 | CPU 2 级缓存。",
            "CPU 2 级缓存 | CPU2 缓存。",
            "CPU 缓存 | 处理器缓存。",
            "CPU2 缓存 | CPU 2 GHz 缓存。",
            "GPU2 显存 | GPU 2 GB 显存。",
            "CPU2 缓存 | CPU 2 ghz 缓存。",
            "GPU 2 GB 显存 | GPU 4 GB 显存。",
            "CPU 2 级缓存 | CPU 3 级缓存。",
            "CPU 2 级缓存 | CPU 缓存。",
            "GPU 2 个核心 | GPU 4 个核心。",
            "CPU 2 核 | CPU 4 核，GPU 2 核。",
            "CPU 2 GHz | CPU 2 MHz。",
            "GPU 2 GB | GPU 2 Gb。",
            "GPU 显存 | graphics processing unit2 的显存。",
            "RAM 读写 | SRAM 读写时序。",
            "RAM 读写 | 内存读写。",
            "ROM 固件 | CD-ROM 固件。",
            "ROM 固件 | PROM 固件。",
            "DBMS 事务 | 数据库事务。",
            "CPU 2 MHz | CPU 2 mHz。",
            "MC 覆盖 | MC/DC 覆盖。",
            "Java v21 虚拟线程 | Java 17 虚拟线程。",
            "CPU 指令周期的计算方法是什么？ | 本节不提供 CPU 指令周期的计算方法。",
            "CPU 指令周期如何计算？ | 课件没有给出 CPU 指令周期的计算公式。",
            "CPU 指令周期如何计算？ | 本页未给出 CPU 指令周期的计算公式。",
            "CPU 使用率实测是多少？ | CPU 使用率是忙碌时间占总时间的比例。",
            "GPU 使用率实测是多少？ | GPU 使用率的定义。CPU 使用率实测为 81%。",
            "GPU 使用率实测是多少？ | GPU 使用率目标为 80%。"
    })
    void rejectsLookalikesAndMissingAnswers(String query, String source) {
        assertThat(engine.search(List.of(doc("other", source)), query, 3)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "CPU 寄存器 | CPU/GPU 共享寄存器。",
            "GPU 显存 | ＣＰＵ／ＧＰＵ 共用显存。",
            "CPU/GPU 计算 | 中央处理器和图形处理器支持并行计算。",
            "中央处理器2级缓存 | CPU 的2级缓存。",
            "CPU 2 个核心 | 中央处理器有 2 个核心。",
            "GPU 2 GB 显存 | 图形处理器配有 2GB 显存。",
            "CPU 2 GHz | CPU 的主频为 2 GHz。",
            "CPU 2 ghz | CPU 的主频为 2 GHz。",
            "CPU 寄存器 | Central Processing Unit 寄存器。",
            "图形处理器显存 | Graphics processing unit 显存。",
            "RAM 读写 | Random Access Memory 读写。",
            "RAM 读写 | 随机存储器读写。",
            "ROM 固件 | Read-only memory 固件。",
            "DBMS 事务 | Database Management System 事务。",
            "RAM/ROM 存储 | 随机存取存储器和只读存储器是存储设备。",
            "ROM 固件 | RAM/ROM 存放数据和固件。",
            "DFD 命名 | Data Flow Diagram 命名规则。",
            "UML 类图 | Unified Modeling Language 类图。",
            "Software Requirements Specification 评审 | SRS 评审过程。",
            "OOA 实例 | Object-Oriented Analysis 实例。",
            "Java v21 虚拟线程 | Java21 支持虚拟线程。",
            "Java21 虚拟线程 | Java v21 支持虚拟线程。",
            "ＣｐＵ 寄存器 | 中央处理器寄存器。",
            "ｇｐｕ 显存 | 图形处理器显存。",
            "CPU 使用率实测是多少？ | CPU 使用率实测为 81%。",
            "CPU 指令周期如何计算？ | 本节不提供 GPU 计算公式，但 CPU 指令周期的计算方法是把各阶段耗时相加。",
            "CPU 指令周期如何计算？ | 本节未提供 CPU 指令周期的计算公式。CPU 指令周期可按取指、译码和执行耗时相加计算。",
            "课件是否给出 CPU 指令周期的计算方法？ | 课件没有给出 CPU 指令周期的计算方法。",
            "软件需求 | 软件需求规格说明书。",
            "内存管理 | 内存管理单元。"
    })
    void preservesValidEvidence(String query, String source) {
        assertThat(engine.search(List.of(doc("target", source)), query, 3))
                .extracting(Bm25Engine.Hit::id).containsExactly("target");
    }

    private static Bm25Engine.Document doc(String id, String text) {
        return new Bm25Engine.Document(id, text);
    }
}
