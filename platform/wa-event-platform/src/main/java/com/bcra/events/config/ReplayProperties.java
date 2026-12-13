package com.bcra.events.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Configuration for authorized DLQ replay. Disabled until OIDC and PostgreSQL are supplied per environment. */
@ConfigurationProperties(prefix = "events.replay")
public class ReplayProperties {
    private boolean enabled;
    private final Oidc oidc = new Oidc();
    private final Datasource datasource = new Datasource();
    private final Datasource migration = new Datasource();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Oidc getOidc() {
        return oidc;
    }

    public Datasource getDatasource() {
        return datasource;
    }

    public Datasource getMigration() {
        return migration;
    }

    public static class Oidc {
        private String issuerUri = "";
        private String audience = "";
        private String supportRole = "support-replay";

        public String getIssuerUri() {
            return issuerUri;
        }

        public void setIssuerUri(String issuerUri) {
            this.issuerUri = issuerUri;
        }

        public String getAudience() {
            return audience;
        }

        public void setAudience(String audience) {
            this.audience = audience;
        }

        public String getSupportRole() {
            return supportRole;
        }

        public void setSupportRole(String supportRole) {
            this.supportRole = supportRole;
        }
    }

    public static class Datasource {
        private String url = "";
        private String username = "";
        private String password = "";

        public String getUrl() {
            return url;
        }

        public void setUrl(String url) {
            this.url = url;
        }

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }
    }
}
