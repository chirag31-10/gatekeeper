package com.chirag.gatekeeper.gateway;

import com.chirag.gatekeeper.gateway.client.ManagementApiClient;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(properties = {
		"spring.kafka.admin.auto-create=false",
		"spring.kafka.listener.auto-startup=false"
})
class SmartGatewayServiceApplicationTests {

	@MockitoBean
	private ManagementApiClient managementApiClient;

	@Test
	void contextLoads() {
	}

}
