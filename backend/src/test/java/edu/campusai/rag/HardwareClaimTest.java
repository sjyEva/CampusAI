package edu.campusai.rag;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HardwareClaimTest {
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "CPU 主频为 3.2 吉赫兹。 | CPU 主频为 3.2 兆赫兹。 | false",
            "CPU 主频为 3.2 吉赫兹。 | CPU 主频为 3.2 GHz。 | true",
            "CPU 主频为 3.2 ghz。 | CPU 主频为 3.2 mhz。 | false",
            "CPU 主频为 3.2 ghz。 | CPU 主频为 3.2 GHz。 | true",
            "频率为 3.2 mHz。 | 频率为 3.2 MHz。 | false",
            "频率为 3.2 mHz。 | 频率为 3.2。 | false",
            "显存频率是 850 MHz。 | 显存频率是 850 兆赫兹。 | true",
            "采样频率为 48 千赫兹。 | 采样频率为 48 赫兹。 | false",
            "CPU 利用率为 72%，GPU 利用率为 97%。 | CPU 利用率为 97%。 | false",
            "CPU 利用率为 72%，GPU 利用率为 97%。 | 中央处理器利用率为 72%。 | true",
            "图形处理器利用率为 97%。 | CPU 利用率为 97%。 | false",
            "CPU 利用率为 72%，GPU 利用率为 97%。 | GPU 利用率为 97%，CPU 利用率为 72%。 | true",
            "CPU 利用率为 72%，GPU 利用率为 97%。 | GPU 利用率为 72%，CPU 利用率为 97%。 | false",
            "CPU 利用率为72% 而 GPU 利用率为97%。 | CPU 利用率为97%。 | false",
            "CPU 利用率为72%、GPU 利用率为97%。 | CPU 利用率为97%。 | false",
            "CPU utilization is 72%. GPU utilization is 97%. | CPU utilization is 97%. | false",
            "GPU 利用率为97%。 | CPU97%。 | false",
            "Graphics Processing Unit utilization is 97%. | CPU 利用率为 97%。 | false",
            "CPU 利用率为 72%，主频 3.2 GHz。 | 中央处理器主频 3.2 GHz。 | true"
    })
    void checksHardwareEvidence(String source, String claim, boolean expected) {
        assertEquals(expected, ClaimQuantities.supported(claim, source, 0, source.length()));
    }
}
