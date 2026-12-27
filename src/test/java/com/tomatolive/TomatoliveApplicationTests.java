package com.tomatolive;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@Disabled("Needs Postgres and Redis (docker compose up -d)")
@SpringBootTest
class TomatoliveApplicationTests {

	@Test
	void contextLoads() {
	}

}
