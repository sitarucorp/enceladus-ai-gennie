package com.enceladus.ai.gennie.ingestions;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class EnceladusAiDocumentIngestionApplication {

	public static void main(String[] args) {
		SpringApplication.run(EnceladusAiDocumentIngestionApplication.class, args);
	}

}
