package com.homcare.homcare;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class HomecareApplication {

	public static void main(String[] args) {
		SpringApplication.run(HomecareApplication.class, args);
	}

}
