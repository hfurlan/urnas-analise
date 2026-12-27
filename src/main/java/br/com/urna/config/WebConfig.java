package br.com.urna.config;

import java.nio.file.Paths;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Serve os relatorios gerados em {urna.reports-dir} sob /relatorios/arquivos/. */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final AppProperties props;

    public WebConfig(AppProperties props) {
        this.props = props;
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        String reports = Paths.get(props.reportsDir()).toAbsolutePath().normalize().toUri().toString();
        registry.addResourceHandler("/relatorios/arquivos/**")
                .addResourceLocations(reports);
    }
}
