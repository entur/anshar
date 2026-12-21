package no.rutebanken.anshar.integration;

import org.apache.camel.test.spring.junit5.CamelSpringBootTest;
import org.springframework.boot.test.context.SpringBootTest;

@CamelSpringBootTest
@SpringBootTest(webEnvironment= SpringBootTest.WebEnvironment.NONE)
public abstract class SpringBootBaseTest {
}
