package com.example.demo.config;

import com.example.demo.interceptor.PermissionInterceptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.concurrent.TimeUnit;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    @Autowired
    private PermissionInterceptor permissionInterceptor;

    @Bean
    public WebServerFactoryCustomizer<TomcatServletWebServerFactory> tomcatCustomizer() {
        return factory -> factory.addConnectorCustomizers(connector -> 
            connector.setMaxParameterCount(1000));
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/uploads/**")
                .addResourceLocations("file:uploads/")
                .setCacheControl(CacheControl.maxAge(7, TimeUnit.DAYS).cachePublic());
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(permissionInterceptor)
                .addPathPatterns(
                    "/home",
                    "/account", "/account/**",
                    "/accounts/**",
                    "/requests-blotter", "/requests-blotter/**",
                    "/requests-document", "/requests-document/**",
                    "/announcements", "/announcements/**",
                    "/sos-monitoring", "/sos-monitoring/**",
                    "/safety-reports", "/safety-reports/**",
                    "/program-planner", "/program-planner/**",
                    "/program-calendar", "/program-calendar/**",
                    "/api/calendar/**",
                    "/system-settings", "/system-settings/**",
                    "/api/settings/**"
                );
    }
}