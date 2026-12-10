package com.example.menumanager.config;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    @Autowired private ManagerAuthInterceptor managerAuthInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(managerAuthInterceptor)
                .addPathPatterns("/manage", "/manage/**", "/staff", "/staff/**",
                        "/kitchen", "/kitchen/**", "/chef", "/chef/**", "/billing", "/billing/**")
                .excludePathPatterns("/manage/login", "/manage/register", "/manage/logout",
                        "/manage/verify-email", "/manage/verify-email/**",
                        "/manage/forgot-password", "/manage/forgot-password/**",
                        "/manage/reset-password", "/manage/reset-password/**");
    }

    /**
     * Static files have no version in their URLs, so without explicit headers browsers
     * guess how long to keep them and can show old CSS after a release. CSS and JS must
     * be rechecked on every page load (a cheap 304 when unchanged); images change
     * rarely and are kept for a day.
     */
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/css/**")
                .addResourceLocations("classpath:/static/css/")
                .setCacheControl(CacheControl.noCache());
        registry.addResourceHandler("/js/**")
                .addResourceLocations("classpath:/static/js/")
                .setCacheControl(CacheControl.noCache());
        registry.addResourceHandler("/img/**")
                .addResourceLocations("classpath:/static/img/")
                .setCacheControl(CacheControl.maxAge(Duration.ofDays(1)));
    }
}
