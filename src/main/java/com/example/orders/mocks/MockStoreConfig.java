package com.example.orders.mocks;

import java.nio.file.Path;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class MockStoreConfig {

    @Bean
    public MockStore mockStore(@Value("${demo.mock-state-dir:target/mock-state}") String dir) {
        return MockStore.fileBacked(Path.of(dir));
    }
}
