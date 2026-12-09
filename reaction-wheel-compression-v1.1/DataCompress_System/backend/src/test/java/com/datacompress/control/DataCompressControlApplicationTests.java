package com.datacompress.control;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties={"wheel.replay.input-port=0","wheel.replay.receive-port=0","wheel.capture.dir=target/context-captures"})
class DataCompressControlApplicationTests {
    @Test void contextLoads() {}
}
