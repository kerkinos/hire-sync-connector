package io.github.kerkinos.hiresync.erp;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.time.LocalDate;
import java.util.List;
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

    // A page holds 50 machines at most, so the fleet is complete only if every page is read, in order.
    @Test
    void readMachinesAsksForPageAfterPageUntilTheLastPage() {
        stubMachinePage(1, """
                {"items": [{"machineId": 1, "stockNumber": "EX-0042", "fleet": "HIRE", "state": "IN_YARD"}],
                 "page": 1, "pageSize": 50, "totalItems": 2, "lastPage": false}
                """);
        stubMachinePage(2, """
                {"items": [{"machineId": 2, "stockNumber": "EX-0043", "fleet": "HIRE", "state": "ON_HIRE"}],
                 "page": 2, "pageSize": 50, "totalItems": 2, "lastPage": true}
                """);

        List<Machine> machines = erpClient.readMachines("token-1234");

        assertThat(machines).extracting(Machine::stockNumber).containsExactly("EX-0042", "EX-0043");
        assertThat(requestedPages()).containsExactly("1", "2");
    }

    // An ERP that never sets lastPage would otherwise keep the connector asking for pages for ever.
    @Test
    void readMachinesStopsAtAnEmptyPageEvenWhenTheErpDoesNotSayItIsTheLast() {
        stubMachinePage(1, """
                {"items": [{"machineId": 1, "stockNumber": "EX-0042", "fleet": "HIRE", "state": "IN_YARD"}],
                 "page": 1, "pageSize": 50, "totalItems": 1, "lastPage": false}
                """);
        stubMachinePage(2, """
                {"items": [], "page": 2, "pageSize": 50, "totalItems": 1, "lastPage": false}
                """);

        List<Machine> machines = erpClient.readMachines("token-1234");

        assertThat(machines).extracting(Machine::stockNumber).containsExactly("EX-0042");
        assertThat(requestedPages()).containsExactly("1", "2");
    }

    // A hire is only complete with its customer and lines, and one on page 2 is lost unless every page is read.
    @Test
    void readHiresReadsEveryPageAndEachHireWithItsCustomerAndLines() {
        stubHirePage(1, """
                {"items": [{"hireId": 20417, "hireNumber": "H-100231", "kind": "HIRE", "state": "CONFIRMED",
                            "customer": {"accountNo": "A-3301", "name": "Northfield Groundworks Ltd"},
                            "depotCode": "NORTH", "startDate": "2026-11-02", "startTime": "08:00",
                            "lines": [{"lineNo": 1, "stockNumber": "EX-0042", "startDate": "2026-11-02",
                                       "startTime": null, "dueBackDate": "2026-12-04", "returnedDate": "2026-11-27",
                                       "pickupBooked": true, "ratePeriod": "WEEK", "unitPrice": 540.0}]}],
                 "page": 1, "pageSize": 50, "totalItems": 2, "lastPage": false}
                """);
        stubHirePage(2, """
                {"items": [{"hireId": 20418, "hireNumber": "H-100232", "kind": "HIRE", "state": "UNCONFIRMED",
                            "customer": {"accountNo": "A-3302"}, "startDate": "2026-11-09", "lines": []}],
                 "page": 2, "pageSize": 50, "totalItems": 2, "lastPage": true}
                """);

        List<Hire> hires = erpClient.readHires("token-1234");

        assertThat(hires).extracting(Hire::hireNumber).containsExactly("H-100231", "H-100232");
        Hire hire = hires.get(0);
        assertThat(hire.kind()).isEqualTo(Hire.Kind.HIRE);
        assertThat(hire.state()).isEqualTo(Hire.State.CONFIRMED);
        assertThat(hire.customer().accountNo()).isEqualTo("A-3301");
        assertThat(hire.startDate()).isEqualTo(LocalDate.of(2026, 11, 2));
        assertThat(hire.lines())
                .extracting(HireLine::stockNumber, HireLine::startDate, HireLine::startTime, HireLine::returnedDate,
                        HireLine::pickupBooked)
                .containsExactly(tuple("EX-0042", LocalDate.of(2026, 11, 2), null, LocalDate.of(2026, 11, 27), true));
    }

    // The ERP leaves the account type out of some accounts; one of them must not fail the list.
    @Test
    void readAccountsReadsEachAccountAndLeavesAMissingAccountTypeNull() {
        erp.stubFor(get(urlPathEqualTo("/v3/accounts"))
                .withHeader("Authorization", equalTo("Bearer token-1234"))
                .withQueryParam("pageSize", equalTo("50"))
                .withQueryParam("page", equalTo("1"))
                .willReturn(okJson("""
                        {"items": [{"accountNo": "A-3301", "name": "Northfield Groundworks Ltd",
                                    "accountType": "TRADE", "currencyCode": "GBP"},
                                   {"accountNo": "A-3302", "name": "Eastgate Civils Ltd", "currencyCode": "EUR"}],
                         "page": 1, "pageSize": 50, "totalItems": 2, "lastPage": true}
                        """)));

        List<Account> accounts = erpClient.readAccounts("token-1234");

        assertThat(accounts)
                .extracting(Account::accountNo, Account::name, Account::accountType, Account::currencyCode)
                .containsExactly(
                        tuple("A-3301", "Northfield Groundworks Ltd", Account.AccountType.TRADE, "GBP"),
                        tuple("A-3302", "Eastgate Civils Ltd", null, "EUR"));
    }

    // Answers only a request with the token, fleet=HIRE and pageSize=50; any other gets a 404 and fails the test.
    private void stubMachinePage(int page, String body) {
        erp.stubFor(get(urlPathEqualTo("/v3/machines"))
                .withHeader("Authorization", equalTo("Bearer token-1234"))
                .withQueryParam("fleet", equalTo("HIRE"))
                .withQueryParam("pageSize", equalTo("50"))
                .withQueryParam("page", equalTo(String.valueOf(page)))
                .willReturn(okJson(body)));
    }

    // Answers only a request with the token, kind=HIRE and pageSize=50; any other gets a 404 and fails the test.
    private void stubHirePage(int page, String body) {
        erp.stubFor(get(urlPathEqualTo("/v3/hires"))
                .withHeader("Authorization", equalTo("Bearer token-1234"))
                .withQueryParam("kind", equalTo("HIRE"))
                .withQueryParam("pageSize", equalTo("50"))
                .withQueryParam("page", equalTo(String.valueOf(page)))
                .willReturn(okJson(body)));
    }

    // The page numbers the connector asked the ERP for, in the order it asked.
    private List<String> requestedPages() {
        return erp.findAll(getRequestedFor(urlPathEqualTo("/v3/machines"))).stream()
                .map(request -> request.queryParameter("page").firstValue())
                .toList();
    }
}
