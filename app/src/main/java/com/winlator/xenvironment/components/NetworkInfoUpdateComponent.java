package com.winlator.xenvironment.components;

import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;

import com.winlator.core.FileUtils;
import com.winlator.core.NetworkHelper;
import com.winlator.xenvironment.EnvironmentComponent;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

public class NetworkInfoUpdateComponent extends EnvironmentComponent {
    // Primary and alternate DNS names in Epic's Portal/SysFiles/Engine.ini.
    private static final String[] EPIC_SERVICES = {
            "account-public-service-prod03.ol.epicgames.com", "account-public-service-prod.ak.epicgames.com",
            "launcher-public-service-prod06.ol.epicgames.com", "launcher-public-service-prod.ak.epicgames.com"
    };
    // Sign-in web views and service checks listed in Portal/SysFiles/{NamedBaseUrls.json,Engine.ini}.
    private static final String[] SIGN_IN_SERVICES = {
            "accounts.epicgames.com", "accounts.launcher-website-prod07.ol.epicgames.com",
            "www.epicgames.com", "epicgames.com", "launcher.store.epicgames.com", "store.epicgames.com",
            "lightswitch-public-service-prod06.ol.epicgames.com", "lightswitch-public-service-prod.ak.epicgames.com",
            "launcherwaitingroom-public-service-prod06.ol.epicgames.com", "launcherwaitingroom-public-service-prod.ak.epicgames.com",
            "api.epicgames.dev"
    };

    interface Lookup {
        InetAddress[] addresses(String host) throws UnknownHostException;
    }

    private final Consumer<String> epicReport;
    private NetworkHelper networkHelper;
    private ConnectivityManager connectivity;
    private ScheduledThreadPoolExecutor resolver;
    private ScheduledFuture<?> refresh;
    private Network active;
    private LinkProperties properties;
    private int generation;
    private String localHosts;
    private String lastReport;
    private String lastSignInReport;

    public NetworkInfoUpdateComponent() { this(null); }

    public NetworkInfoUpdateComponent(Consumer<String> epicReport) {
        this.epicReport = epicReport;
    }

    private final ConnectivityManager.NetworkCallback networkChanges = new ConnectivityManager.NetworkCallback() {
        @Override public void onLinkPropertiesChanged(Network network, LinkProperties link) { updateNetwork(); }
        @Override public void onLost(Network network) { updateNetwork(); }
    };

    @Override
    public synchronized void start() {
        networkHelper = new NetworkHelper(environment.getContext());
        connectivity = environment.getContext().getSystemService(ConnectivityManager.class);
        if (epicReport != null) {
            resolver = new ScheduledThreadPoolExecutor(1);
            resolver.setRemoveOnCancelPolicy(true);
        }
        connectivity.registerDefaultNetworkCallback(networkChanges);
        updateNetwork();
    }

    private synchronized void updateNetwork() {
        if (connectivity == null) return;
        Network network = connectivity.getActiveNetwork();
        LinkProperties link = network == null ? null : connectivity.getLinkProperties(network);
        if (localHosts != null && Objects.equals(active, network)
                && Objects.equals(properties, link)) return;
        active = network;
        properties = link;
        int current = ++generation;
        lastSignInReport = null;
        lastReport = null;
        if (refresh != null) refresh.cancel(false);
        updateIFAddrsFile(networkHelper.getIFAddresses());
        String ip = networkHelper.getIPv4Address();
        localHosts = epicReport == null ? (ip == null ? "127.0.0.1" : ip) + "\tlocalhost\n"
                : "127.0.0.1\tlocalhost\n::1\tlocalhost\n";
        writeHosts(localHosts);
        if (resolver == null) return;
        if (network == null) {
            report("Android has no active network for Epic’s account and launcher services.");
            return;
        }
        refresh = resolver.scheduleWithFixedDelay(() -> resolveForEpic(network, current), 0, 60, TimeUnit.SECONDS);
    }

    private void resolveForEpic(Network network, int current) {
        StringBuilder entries = new StringBuilder();
        int found = resolveServices(network::getAllByName, entries);
        synchronized (this) {
            if (!isCurrent(network, current)) return;
            // Publish the bootstrap addresses on the first pass before slower web-service lookups.
            // On later passes keep the complete previous snapshot until its replacement is ready.
            if (lastSignInReport == null && !writeHosts(localHosts + entries)) {
                report("Game Desk could not publish Android’s Epic DNS results to Wine.");
                return;
            }
        }
        int web = resolveSignInServices(network::getAllByName, entries);
        synchronized (this) {
            if (!isCurrent(network, current)) return;
            if (!writeHosts(localHosts + entries)) {
                report("Game Desk could not publish Android’s Epic DNS results to Wine.");
                return;
            }
            report("Android resolved " + found + " of " + EPIC_SERVICES.length + " Epic account and launcher service names for Wine.");
            String webReport = "Android resolved " + web + " of " + SIGN_IN_SERVICES.length + " Epic sign-in and storefront names for Wine.";
            if (!webReport.equals(lastSignInReport)) {
                lastSignInReport = webReport;
                epicReport.accept(webReport);
            }
        }
    }

    private boolean isCurrent(Network network, int current) {
        return connectivity != null && generation == current && network.equals(connectivity.getActiveNetwork());
    }

    static int resolveServices(Lookup lookup, StringBuilder entries) {
        return resolveServices(lookup, entries, EPIC_SERVICES);
    }

    static int resolveSignInServices(Lookup lookup, StringBuilder entries) {
        return resolveServices(lookup, entries, SIGN_IN_SERVICES);
    }

    private static int resolveServices(Lookup lookup, StringBuilder entries, String[] hosts) {
        int found = 0;
        for (String host : hosts) {
            try {
                InetAddress[] addresses = lookup.addresses(host);
                for (InetAddress address : addresses)
                    entries.append(address.getHostAddress()).append('\t').append(host).append('\n');
                if (addresses.length > 0) found++;
            } catch (UnknownHostException | SecurityException unavailable) {
                // Let the remaining primary/alternate names resolve independently.
            }
        }
        return found;
    }

    private void report(String message) {
        if (!message.equals(lastReport)) {
            lastReport = message;
            epicReport.accept(message);
        }
    }

    private boolean writeHosts(String content) {
        Path target = new File(environment.getRootFS().getRootDir(), "etc/hosts").toPath();
        // The guest can read this file during a network change. Publish the complete snapshot at once.
        Path pending = target.resolveSibling("hosts.nth-pending");
        try {
            Files.write(pending, content.getBytes(StandardCharsets.UTF_8));
            Files.move(pending, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException unavailable) { return false; }
    }

    @Override
    public synchronized void stop() {
        if (connectivity == null) return;
        connectivity.unregisterNetworkCallback(networkChanges);
        connectivity = null;
        generation++;
        if (resolver != null) {
            resolver.shutdownNow();
            if (localHosts != null) writeHosts(localHosts);
            resolver = null;
        }
        localHosts = null;
        lastReport = null;
    }

    private void updateIFAddrsFile(List<NetworkHelper.IFAddress> ifAddresses) {
        File file = new File(environment.getRootFS().getTmpDir(), "ifaddrs");
        StringBuilder content = new StringBuilder();
        for (NetworkHelper.IFAddress address : ifAddresses) {
            if (content.length() > 0) content.append('\n');
            content.append(address);
        }
        FileUtils.writeString(file, content.length() == 0 ? new NetworkHelper.IFAddress().toString() : content.toString());
    }
}
