package ru.shturmanai;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;


@SpringBootApplication
public class ShturmanAiApplication {

	public static void main(String[] args) {
		ru.shturmanai.service.provider.ProviderCallGate.configureTransport();
		SpringApplication.run(ShturmanAiApplication.class, args);
	}

}
