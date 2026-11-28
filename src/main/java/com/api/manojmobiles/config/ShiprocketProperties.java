package com.api.manojmobiles.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConfigurationProperties(prefix = "app.shiprocket")
@Getter
@Setter
public class ShiprocketProperties {
    private boolean enabled = true;
    private String baseUrl = "https://apiv2.shiprocket.in/v1/external";
    private String email;
    private String password;
    private String pickupLocation = "Primary";
    private String pickupPincode;
    private String webhookSecret;
    private boolean autoCreateOnConfirm = false;
    private double defaultLengthCm = 20.0;
    private double defaultBreadthCm = 12.0;
    private double defaultHeightCm = 8.0;
    private double defaultWeightKg = 0.5;
}
