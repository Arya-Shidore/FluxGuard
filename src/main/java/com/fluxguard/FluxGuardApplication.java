package com.fluxguard;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.info.Contact;
import io.swagger.v3.oas.annotations.info.Info;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.EnableAspectJAutoProxy;

@SpringBootApplication
@EnableAspectJAutoProxy
@OpenAPIDefinition(
    info = @Info(
        title = "FluxGuard API",
        version = "1.0.0",
        description = "Distributed Rate Limiter — Token Bucket + Sliding Window over Redis with Prometheus observability",
        contact = @Contact(name = "FluxGuard", url = "https://github.com/fluxguard")
    )
)
public class FluxGuardApplication {

    public static void main(String[] args) {
        SpringApplication.run(FluxGuardApplication.class, args);
    }
}
