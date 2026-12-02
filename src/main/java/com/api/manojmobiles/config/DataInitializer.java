package com.api.manojmobiles.config;

import com.api.manojmobiles.entity.User;
import com.api.manojmobiles.entity.enums.Role;
import com.api.manojmobiles.entity.enums.UserStatus;
import com.api.manojmobiles.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class DataInitializer implements CommandLineRunner {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    @Autowired(required = false)
    private JdbcTemplate jdbcTemplate;

    @Value("${app.initial-admin.name:Super Admin}")
    private String adminName;

    @Value("${app.initial-admin.email:admin@manojmobiles.com}")
    private String adminEmail;

    @Value("${app.initial-admin.password:Admin@123}")
    private String adminPassword;

    @Value("${app.initial-admin.phone:9999999999}")
    private String adminPhone;

    @Override
    public void run(String... args) throws Exception {
        // Ensure PostgreSQL schema supports OAuth users (nullable phone/password) and all current enum values
        if (jdbcTemplate != null) {
            List<String> ddlStatements = List.of(
                    // Drop any stale Postgres enum CHECK constraints (even if auto-named) before recreating
                    """
                    DO $$
                    DECLARE r RECORD;
                    BEGIN
                        FOR r IN
                            SELECT c.conrelid::regclass::text AS tbl, c.conname
                            FROM pg_constraint c
                            WHERE c.contype = 'c'
                              AND c.conrelid::regclass::text IN (
                                  'order_status_history', 'orders', 'payment', 'shipment', 'return_request', 'return_requests'
                              )
                              AND (
                                  pg_get_constraintdef(c.oid) ILIKE '%status%IN (%'
                                  OR pg_get_constraintdef(c.oid) ILIKE '%delivery_type%IN (%'
                              )
                        LOOP
                            EXECUTE format('ALTER TABLE %s DROP CONSTRAINT IF EXISTS %I', r.tbl, r.conname);
                        END LOOP;
                    END $$;
                    """,
                    "ALTER TABLE order_status_history DROP CONSTRAINT IF EXISTS order_status_history_status_check",
                    "ALTER TABLE order_status_history ADD CONSTRAINT order_status_history_status_check CHECK (status IN ('PLACED','CONFIRMED','PACKED','SHIPPED','OUT_FOR_DELIVERY','DELIVERED','CANCELLED','RETURNED','PAYMENT_FAILED'))",
                    "ALTER TABLE orders DROP CONSTRAINT IF EXISTS orders_order_status_check",
                    "ALTER TABLE orders ADD CONSTRAINT orders_order_status_check CHECK (order_status IN ('PLACED','CONFIRMED','PACKED','SHIPPED','OUT_FOR_DELIVERY','DELIVERED','CANCELLED','RETURNED','PAYMENT_FAILED'))",
                    "ALTER TABLE orders DROP CONSTRAINT IF EXISTS orders_delivery_type_check",
                    "ALTER TABLE orders ADD CONSTRAINT orders_delivery_type_check CHECK (delivery_type IN ('HYPERLOCAL','STANDARD'))",
                    "ALTER TABLE orders DROP CONSTRAINT IF EXISTS orders_payment_status_check",
                    "ALTER TABLE orders ADD CONSTRAINT orders_payment_status_check CHECK (payment_status IN ('PENDING','SUCCESS','FAILED','REFUND_PENDING','REFUNDED','REFUND_FAILED'))",
                    "ALTER TABLE payment DROP CONSTRAINT IF EXISTS payment_status_check",
                    "ALTER TABLE payment ADD CONSTRAINT payment_status_check CHECK (status IN ('PENDING','SUCCESS','FAILED','REFUND_PENDING','REFUNDED','REFUND_FAILED'))",
                    "ALTER TABLE shipment DROP CONSTRAINT IF EXISTS shipment_current_status_check",
                    "ALTER TABLE shipment ADD CONSTRAINT shipment_current_status_check CHECK (current_status IN ('PLACED','CONFIRMED','PACKED','SHIPPED','OUT_FOR_DELIVERY','DELIVERED','CANCELLED','RETURNED','PAYMENT_FAILED'))",
                    "ALTER TABLE return_request DROP CONSTRAINT IF EXISTS return_request_status_check",
                    "ALTER TABLE return_request ADD CONSTRAINT return_request_status_check CHECK (status IN ('REQUESTED','APPROVED','PICKED','REFUNDED','REJECTED'))",
                    "ALTER TABLE return_requests DROP CONSTRAINT IF EXISTS return_requests_status_check",
                    "ALTER TABLE return_requests ADD CONSTRAINT return_requests_status_check CHECK (status IN ('REQUESTED','APPROVED','PICKED','REFUNDED','REJECTED'))",
                    "ALTER TABLE users ALTER COLUMN phone DROP NOT NULL",
                    "ALTER TABLE users ALTER COLUMN password_hash DROP NOT NULL",
                    // Replace legacy unique(cart_id, variant_id) constraint on cart_item so same variant with different protection plans can coexist
                    """
                    DO $$
                    DECLARE r RECORD;
                    BEGIN
                        FOR r IN
                            SELECT c.conname
                            FROM pg_constraint c
                            WHERE c.contype = 'u'
                              AND c.conrelid = 'cart_item'::regclass
                        LOOP
                            EXECUTE format('ALTER TABLE cart_item DROP CONSTRAINT IF EXISTS %I', r.conname);
                        END LOOP;
                    END $$;
                    """,
                    "CREATE UNIQUE INDEX IF NOT EXISTS uk_cart_item_no_plan ON cart_item (cart_id, variant_id) WHERE protection_plan_id IS NULL",
                    "CREATE UNIQUE INDEX IF NOT EXISTS uk_cart_item_with_plan ON cart_item (cart_id, variant_id, protection_plan_id) WHERE protection_plan_id IS NOT NULL",
                    "CREATE UNIQUE INDEX IF NOT EXISTS uk_ppp_product_plan_null_variant ON product_protection_plans (product_id, protection_plan_id) WHERE variant_id IS NULL",
                    "CREATE UNIQUE INDEX IF NOT EXISTS uk_ppp_variant_plan ON product_protection_plans (variant_id, protection_plan_id) WHERE variant_id IS NOT NULL"
            );
            for (String ddl : ddlStatements) {
                try {
                    jdbcTemplate.execute(ddl);
                } catch (Exception ex) {
                    log.debug("Skipping startup DDL '{}': {}", ddl.trim().split("\\R")[0], ex.getMessage());
                }
            }
        }

        if (!userRepository.existsByRole(Role.ADMIN)) {
            log.info("No Admin found in database. Initializing default Super Admin...");
            User admin = User.builder()
                    .name(adminName)
                    .email(adminEmail)
                    .phone(adminPhone)
                    .passwordHash(passwordEncoder.encode(adminPassword))
                    .role(Role.ADMIN)
                    .status(UserStatus.ACTIVE)
                    .createdAt(LocalDateTime.now())
                    .updatedAt(LocalDateTime.now())
                    .build();

            userRepository.save(admin);
            log.info("Super Admin created successfully! Email: {} | Password: {}", adminEmail, adminPassword);
        } else {
            log.info("Admin account already exists. Skipping initial admin creation.");
        }
    }
}

