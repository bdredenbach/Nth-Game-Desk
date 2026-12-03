package com.winlator.xenvironment.components;

import org.junit.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.security.cert.Certificate;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLHandshakeException;

import static org.junit.Assert.*;

public class EaNetworkTest {
    @Test public void storefrontLocalhostStaysOnLoopbackWhenWifiHasAnAddress() {
        String lan = "192.0.2.42";
        String expected = "127.0.0.1\tlocalhost\n::1\tlocalhost\n";
        assertEquals(expected, NetworkInfoUpdateComponent.localEntries(true, lan));
        assertEquals(expected, NetworkInfoUpdateComponent.localEntries(true, null));
        assertEquals(lan + "\tlocalhost\n", NetworkInfoUpdateComponent.localEntries(false, lan));
    }

    @Test public void installsOnlyResolvedEaAccountHosts() throws Exception {
        Set<String> requested = new HashSet<>();
        StringBuilder hosts = new StringBuilder();
        int count = NetworkInfoUpdateComponent.resolveEaServices(host -> {
            requested.add(host);
            if (host.equals("accounts.ea.com")) throw new UnknownHostException();
            return new InetAddress[]{InetAddress.getByAddress(new byte[]{(byte) 192, 0, 2, 8})};
        }, hosts);
        assertEquals(new HashSet<>(Arrays.asList("accounts.ea.com", "signin.ea.com")), requested);
        assertEquals(1, count);
        assertEquals("192.0.2.8\tsignin.ea.com\n", hosts.toString());
    }

    @Test public void httpsCheckRecordsAnHttpResponseEvenWhenTheRootPageIsMissing() throws Exception {
        Response connection = new Response(null);
        assertEquals("HTTP 404", NetworkInfoUpdateComponent.checkHttps(connection));
        assertEquals("HEAD", connection.getRequestMethod());
        assertFalse(connection.getInstanceFollowRedirects());
        assertFalse(connection.getUseCaches());
        assertTrue(connection.getConnectTimeout() > 0 && connection.getReadTimeout() > 0);
        assertTrue(connection.disconnected);
    }

    @Test public void distinguishesDnsTlsAndTimeoutWithoutReportingRequestDetails() throws Exception {
        assertEquals("name lookup failed", NetworkInfoUpdateComponent.checkHttps(new Response(new UnknownHostException())));
        Response tls = new Response(new SSLHandshakeException("private details"));
        assertEquals("TLS failed", NetworkInfoUpdateComponent.checkHttps(tls));
        assertTrue(tls.disconnected);
        assertEquals("timed out", NetworkInfoUpdateComponent.checkHttps(new Response(new SocketTimeoutException())));
        assertEquals("connection unavailable", NetworkInfoUpdateComponent.checkHttps(new Response(new IOException())));
    }

    private static final class Response extends HttpsURLConnection {
        private final IOException failure;
        boolean disconnected;

        Response(IOException failure) throws Exception {
            super(new URL("https://example.invalid/"));
            this.failure = failure;
        }

        @Override public int getResponseCode() throws IOException {
            if (failure != null) throw failure;
            return 404;
        }

        @Override public void disconnect() { disconnected = true; }
        @Override public boolean usingProxy() { return false; }
        @Override public void connect() { throw new AssertionError(); }
        @Override public String getCipherSuite() { throw new AssertionError(); }
        @Override public Certificate[] getLocalCertificates() { throw new AssertionError(); }
        @Override public Certificate[] getServerCertificates() { throw new AssertionError(); }
    }
}
