package br.com.urna;

import br.com.urna.config.AppProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class UrnasAnaliseApplication {

    public static void main(String[] args) {
        SpringApplication.run(UrnasAnaliseApplication.class, args);
    }
}
