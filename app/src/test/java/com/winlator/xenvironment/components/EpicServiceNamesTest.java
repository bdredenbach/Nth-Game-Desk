package com.winlator.xenvironment.components;

import org.junit.Test;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.*;

public class EpicServiceNamesTest {
    @Test public void publishesBothFamiliesAndKeepsOtherServicesWhenOneLookupFails() throws Exception {
        InetAddress ipv4 = InetAddress.getByAddress(new byte[]{(byte)192, 0, 2, 7});
        byte[] address = new byte[16];
        address[15] = 1;
        InetAddress ipv6 = InetAddress.getByAddress(address);
        StringBuilder entries = new StringBuilder();
        Set<String> requested = new HashSet<>();
        int found = NetworkInfoUpdateComponent.resolveServices(host -> {
            requested.add(host);
            if (host.startsWith("account-")) throw new UnknownHostException();
            return new InetAddress[]{ipv4, ipv6};
        }, entries);
        assertEquals(4, requested.size());
        assertEquals(2, found);
        assertFalse(entries.toString().contains("account-"));
        for (String host : requested) if (host.startsWith("launcher-")) {
            assertTrue(entries.toString().contains(ipv4.getHostAddress() + "\t" + host + "\n"));
            assertTrue(entries.toString().contains(ipv6.getHostAddress() + "\t" + host + "\n"));
        }
        requested.clear();
        NetworkInfoUpdateComponent.Lookup lookup = host -> {
            assertTrue(requested.add(host));
            if (host.startsWith("lightswitch-")) throw new UnknownHostException();
            return new InetAddress[]{ipv4};
        };
        int signIn = NetworkInfoUpdateComponent.resolveSignInServices(lookup, entries);
        assertEquals(2, signIn);
        assertEquals(2, requested.size());
        int storefront = NetworkInfoUpdateComponent.resolveStorefrontServices(lookup, entries);
        assertEquals(requested.size() - 2, signIn + storefront);
        assertTrue(entries.toString().contains("\taccounts.epicgames.com\n"));
        assertTrue(entries.toString().contains("\tlauncher.store.epicgames.com\n"));
        assertTrue(entries.toString().contains("\tlauncher-public-service-prod06.ol.epicgames.com\n"));
        assertFalse(entries.toString().contains("lightswitch-"));
    }
}
