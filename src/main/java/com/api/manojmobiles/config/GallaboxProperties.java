package com.api.manojmobiles.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConfigurationProperties(prefix = "app.gallabox")
@Getter
@Setter
public class GallaboxProperties {
    private String baseUrl = "https://server.gallabox.com/devapi";
    private String accountId;
    private String apiKey;
    private String apiSecret;
    private String channelId;
    private boolean enabled = true;
}
