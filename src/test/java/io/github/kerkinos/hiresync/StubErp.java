package io.github.kerkinos.hiresync;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

import com.github.tomakehurst.wiremock.WireMockServer;

/** The stub ERP: serves the files under stubs/erp on port 8089 until it is stopped. */
public class StubErp {

    public static void main(String[] args) {
        // Java's HTTP client and WireMock clash on HTTP/2 over plain http, so WireMock speaks HTTP/1.1 only.
        // WireMock's admin API has no login, so only this machine may reach the stub.
        WireMockServer erp = new WireMockServer(options()
                .port(8089)
                .bindAddress("127.0.0.1")
                .usingFilesUnderDirectory("stubs/erp")
                .http2PlainDisabled(true));
        erp.start();
        // WireMock's server threads keep the process running after main returns.
        System.out.println("Stub ERP at " + erp.baseUrl());
    }
}
