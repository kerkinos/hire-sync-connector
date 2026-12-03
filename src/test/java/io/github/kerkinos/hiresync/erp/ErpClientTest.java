package io.github.kerkinos.hiresync.erp;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.wiremock.spring.ConfigureWireMock;
import org.wiremock.spring.EnableWireMock;
import org.wiremock.spring.InjectWireMock;
import org.wiremock.spring.WireMockConfigurationCustomizer;

// WireMock plays the ERP and puts its own address into the erp.base-url setting.
@SpringBootTest(properties = {"erp.username=test-user", "erp.password=test-password"})
@EnableWireMock(@ConfigureWireMock(name = "erp", baseUrlProperties = "erp.base-url",
        configurationCustomizers = ErpClientTest.PlainHttp1Only.class))
class ErpClientTest {

    // The JDK's HTTP client tries to upgrade a plain-http connection to HTTP/2, and WireMock then drops
    // the connection on the login POST (EOFException). Keeping WireMock on HTTP/1.1 avoids that.
    // Only tests are affected: a real ERP is on https, where the upgrade does not happen.
    static class PlainHttp1Only implements WireMockConfigurationCustomizer {
        @Override
        public void customize(WireMockConfiguration configuration, ConfigureWireMock annotation) {
            configuration.http2PlainDisabled(true);
        }
    }

    @InjectWireMock("erp")
    WireMockServer erp;

    @Autowired
    ErpClient erpClient;

    // The ERP answers with the token as plain text and a line break; a token with the line break would be refused.
    @Test
    void loginSendsTheCredentialsAsJsonAndReturnsTheTokenWithoutTheLineBreak() {
        erp.stubFor(post("/v3/login").willReturn(ok("token-1234\n").withHeader("Content-Type", "text/plain")));

        String token = erpClient.login();

        assertThat(token).isEqualTo("token-1234");
        erp.verify(postRequestedFor(urlEqualTo("/v3/login"))
                .withHeader("Content-Type", equalTo("application/json"))
                .withRequestBody(equalToJson("{\"username\": \"test-user\", \"password\": \"test-password\"}")));
    }
}
