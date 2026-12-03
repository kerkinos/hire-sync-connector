package io.github.kerkinos.hiresync;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class HireSyncConnectorApplication {
    public static void main(String[] args) {
        SpringApplication.run(HireSyncConnectorApplication.class, args);
    }

    // The one source of the current moment, so a test can put a fixed clock in its place.
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
