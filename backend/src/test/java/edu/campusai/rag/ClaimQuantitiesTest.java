package edu.campusai.rag;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

class ClaimQuantitiesTest {
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "百分之９５.００ | 答案为95%",
            "延迟为−0.50 ms | 耗时-0.5毫秒",
            "平均耗时为１,２５０微秒 | 耗时1250μs",
            "服务监听80，443端口 | 监听443端口",
            "CPU95% | CPU占用率95%",
            "增长5个百分点 | 提升5百分点",
            "采用关键词检索。 | BM25 是关键词检索。",
            "频率是2.5GHz | 采用2.50 GHz",
            "阈值为1e-3 | 阈值为0.001"
    })
    void acceptsEquivalentForms(String source, String text) {
        assertTrue(ClaimQuantities.supported(text, source, 0, source.length()));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "延迟为-3秒 | 延迟为3秒",
            "衡量结果为95‰ | 衡量结果为95%",
            "每次花费5秒 | 每次花费5毫秒",
            "提升5% | 提升5个百分点",
            "吞吐为100MB | 吞吐为100GB",
            "速率为100 Mbps | 速率为100 Gbps",
            "带宽10 MB/s | 存储10 MB",
            "CPU占用率70% | CPU99%",
            "服务监听80，443端口 | 监听80443端口",
            "数量为1 | 数量为1万",
            "查找了15次 | 查找了5次",
            "正确率为99.5% | 正确率为99%",
            "BM25 | 需要25次",
            "平均值为2，范围未给出 | 平均值2，最大值3"
    })
    void rejectsDifferentQuantities(String source, String text) {
        assertFalse(ClaimQuantities.supported(text, source, 0, source.length()));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "与上次相比为-15% | 15% | 结果为15%",
            "准确率仅为75% | 准确率仅为75 | 结果为75",
            "延时为150 ms | 延时为150 | 延时为150",
            "命中率为99.5% | 5% | 比例为5%"
    })
    void clippedQuantitiesAreNotEvidence(String source, String quote, String text) {
        int start = source.indexOf(quote);
        assertFalse(ClaimQuantities.supported(text, source, start, start + quote.length()));
    }
}
