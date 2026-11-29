package com.chirag.gatekeeper.analytics;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {
		"spring.kafka.listener.auto-startup=false",
		"spring.data.mongodb.auto-index-creation=false"
})
class AnalyticsServiceApplicationTests {

	@Test
	void contextLoads() {
	}

}
