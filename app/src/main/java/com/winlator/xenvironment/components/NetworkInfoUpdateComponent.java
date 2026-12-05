package com.winlator.xenvironment.components;

import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;

import com.winlator.core.FileUtils;
import com.winlator.games.EaDisplaySession;
import com.winlator.core.NetworkHelper;
import com.winlator.xenvironment.EnvironmentComponent;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.URL;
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

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLException;

public class NetworkInfoUpdateComponent extends EnvironmentComponent {
    // Primary and alternate DNS names in Epic's Portal/SysFiles/Engine.ini.
    private static final String[] EPIC_SERVICES = {
            "account-public-service-prod03.ol.epicgames.com", "account-public-service-prod.ak.epicgames.com",
            "launcher-public-service-prod06.ol.epicgames.com", "launcher-public-service-prod.ak.epicgames.com"
    };
    // Sign-in web views and service checks listed in Portal/SysFiles/{NamedBaseUrls.json,Engine.ini}.
    private static final String[] SIGN_IN_SERVICES = {
            "accounts.epicgames.com", "accounts.launcher-website-prod07.ol.epicgames.com"
    };
    private static final String[] STOREFRONT_SERVICES = {
            "www.epicgames.com", "epicgames.com", "launcher.store.epicgames.com", "store.epicgames.com",
            "lightswitch-public-service-prod06.ol.epicgames.com", "lightswitch-public-service-prod.ak.epicgames.com",
            "launcherwaitingroom-public-service-prod06.ol.epicgames.com", "launcherwaitingroom-public-service-prod.ak.epicgames.com",
            "api.epicgames.dev"
    };

    private static final String[] EA_ACCOUNT_HOSTS = {"accounts.ea.com", "signin.ea.com"};
    private static final String[] BATTLE_HOSTS = {"account.battle.net", "distribution.version.battle.net"};
    private static final String LOOPBACK = "127.0.0.1\tlocalhost\n::1\tlocalhost\n";

    interface Lookup {
        InetAddress[] addresses(String host) throws UnknownHostException;
    }

    private final Consumer<String> epicReport;
    private final Consumer<String> battleReport;
    private Consumer<String> sessionReport;
    private boolean eaLauncher;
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
    private String startupDnsResult;

    public NetworkInfoUpdateComponent() { this(null); }

    public NetworkInfoUpdateComponent(Consumer<String> epicReport) {
        this(epicReport, null);
    }

    public NetworkInfoUpdateComponent(Consumer<String> epicReport, Consumer<String> battleReport) {
        this.epicReport = epicReport;
        this.battleReport = battleReport;
    }

    private final ConnectivityManager.NetworkCallback networkChanges = new ConnectivityManager.NetworkCallback() {
        @Override public void onLinkPropertiesChanged(Network network, LinkProperties link) { updateNetwork(); }
        @Override public void onLost(Network network) { updateNetwork(); }
    };

    @Override
    public synchronized void start() {
        networkHelper = new NetworkHelper(environment.getContext());
        connectivity = environment.getContext().getSystemService(ConnectivityManager.class);
        sessionReport = epicReport != null ? epicReport : battleReport;
        if (sessionReport == null) sessionReport = EaDisplaySession.networkReporter(environment.getContext());
        eaLauncher = epicReport == null && battleReport == null && sessionReport != null;
        if (sessionReport != null) {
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
        boolean sameNetwork = localHosts != null && network != null && network.equals(active);
        active = network;
        properties = link;
        int current = ++generation;
        if (!sameNetwork) {
            lastSignInReport = null;
            lastReport = null;
            startupDnsResult = null;
        }
        if (refresh != null) refresh.cancel(false);
        updateIFAddrsFile(networkHelper.getIFAddresses());
        localHosts = localEntries(sessionReport != null, networkHelper.getIPv4Address());
        boolean wroteLocal = resolver != null && sameNetwork || writeHosts(localHosts);
        if (resolver == null) return;
        if (battleReport != null) {
            if (!sameNetwork) report(wroteLocal ? "Wine localhost uses loopback for the Battle.net update agent."
                    : "Game Desk could not write the Battle.net loopback mapping.");
            if (network == null) {
                finishStartupLookup("Battle.net is starting without an active Android network.");
                report(startupDnsResult);
            } else {
                refresh = resolver.scheduleWithFixedDelay(() -> resolveForBattle(network, current), 0, 60, TimeUnit.SECONDS);
                resolver.execute(() -> checkAccountHttps(network, current, BATTLE_HOSTS[0], "/login/en/login.app?app=app"));
            }
            return;
        }
        if (eaLauncher && !sameNetwork) {
            report(wroteLocal ? "Wine localhost uses loopback for this EA session."
                    : "Could not write Wine’s localhost entry for EA.");
        }
        if (network == null) {
            report(eaLauncher ? "Android has no active network for EA."
                    : "Android has no active network for Epic’s account and launcher services.");
            if (!eaLauncher) finishStartupLookup("Epic is starting without an active Android network.");
            return;
        }
        if (eaLauncher) {
            refresh = resolver.scheduleWithFixedDelay(() -> resolveForEa(network, current), 0, 60, TimeUnit.SECONDS);
            resolver.execute(() -> {
                for (String host : EA_ACCOUNT_HOSTS) checkAccountHttps(network, current, host, "/");
            });
        } else {
            refresh = resolver.scheduleWithFixedDelay(() -> resolveForEpic(network, current), 0, 60, TimeUnit.SECONDS);
        }
    }

    static String localEntries(boolean storefront, String ip) {
        return storefront ? LOOPBACK : (ip == null ? "127.0.0.1" : ip) + "\tlocalhost\n";
    }

    private void resolveForEa(Network network, int current) {
        StringBuilder entries = new StringBuilder();
        int found = resolveEaServices(network::getAllByName, entries);
        synchronized (this) {
            if (!isCurrent(network, current)) return;
            if (!writeHosts(localHosts + entries)) {
                report("Could not write EA account hostnames to Wine.");
                return;
            }
            report("Android supplied Wine with " + found + " of " + EA_ACCOUNT_HOSTS.length + " EA account hostnames.");
        }
    }

    static int resolveEaServices(Lookup lookup, StringBuilder entries) {
        return resolveServices(lookup, entries, EA_ACCOUNT_HOSTS);
    }

    private void resolveForBattle(Network network, int current) {
        StringBuilder entries = new StringBuilder();
        int found = resolveServices(network::getAllByName, entries, BATTLE_HOSTS);
        synchronized (this) {
            if (!isCurrent(network, current)) return;
            String result = writeHosts(localHosts + entries)
                    ? "Android supplied Wine with " + found + "/" + BATTLE_HOSTS.length + " Battle.net login and catalog hostnames."
                    : "Game Desk could not publish Battle.net hostnames to Wine.";
            finishStartupLookup(result);
            report(result);
        }
    }

    private void checkAccountHttps(Network network, int current, String host, String path) {
        synchronized (this) {
            if (!isCurrent(network, current)) return;
        }
        String result;
        try {
            URL url = new URL("https://" + host + path);
            result = checkHttps((HttpsURLConnection) network.openConnection(url));
        } catch (IOException | SecurityException e) {
            result = "connection unavailable";
        }
        synchronized (this) {
            if (isCurrent(network, current)) sessionReport.accept("Android HTTPS · " + host + " · " + result);
        }
    }

    static String checkHttps(HttpsURLConnection connection) {
        try {
            connection.setRequestMethod("HEAD");
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(4000);
            connection.setReadTimeout(4000);
            int status = connection.getResponseCode();
            return status >= 100 ? "HTTP " + status : "no HTTP response";
        } catch (UnknownHostException e) {
            return "name lookup failed";
        } catch (SSLException e) {
            return "TLS failed";
        } catch (SocketTimeoutException e) {
            return "timed out";
        } catch (IOException | SecurityException e) {
            return "connection unavailable";
        } finally {
            connection.disconnect();
        }
    }

    private void resolveForEpic(Network network, int current) {
        StringBuilder entries = new StringBuilder();
        int found = resolveServices(network::getAllByName, entries);
        synchronized (this) {
            if (!isCurrent(network, current)) return;
            // Publish the bootstrap addresses on the first pass before slower web-service lookups.
            // On later passes keep the complete previous snapshot until its replacement is ready.
            if (startupDnsResult == null) writeHosts(localHosts + entries);
        }
        int signIn = resolveSignInServices(network::getAllByName, entries);
        synchronized (this) {
            if (!isCurrent(network, current)) return;
            if (startupDnsResult == null) {
                boolean published = writeHosts(localHosts + entries);
                finishStartupLookup(published
                        ? "Before Epic launch, Wine received DNS results for " + found + "/" + EPIC_SERVICES.length
                                + " account and launcher names and " + signIn + "/" + SIGN_IN_SERVICES.length + " sign-in names."
                        : "Game Desk could not write Epic’s startup DNS results. Continuing launch.");
            }
        }
        int web = signIn + resolveStorefrontServices(network::getAllByName, entries);
        synchronized (this) {
            if (!isCurrent(network, current)) return;
            if (!writeHosts(localHosts + entries)) {
                report("Game Desk could not publish Android’s Epic DNS results to Wine.");
                return;
            }
            report("Android resolved " + found + " of " + EPIC_SERVICES.length + " Epic account and launcher service names for Wine.");
            String webReport = "Android resolved " + web + " of " + (SIGN_IN_SERVICES.length + STOREFRONT_SERVICES.length) + " Epic sign-in and storefront names for Wine.";
            if (!webReport.equals(lastSignInReport)) {
                lastSignInReport = webReport;
                sessionReport.accept(webReport);
            }
        }
    }

    private void finishStartupLookup(String message) {
        startupDnsResult = message;
        notifyAll();
    }

    public void awaitEpicStartupDns() throws InterruptedException {
        awaitEpicStartupDns(4000);
    }

    synchronized void awaitEpicStartupDns(long timeoutMs) throws InterruptedException {
        if (epicReport == null) return;
        String result = awaitStartupLookup(timeoutMs);
        epicReport.accept(result != null ? result
                : "Epic’s startup DNS lookup is still running. Continuing launch after " + timeoutMs + " ms.");
    }

    public synchronized void awaitBattleStartupDns() throws InterruptedException {
        if (battleReport != null && awaitStartupLookup(4000) == null)
            battleReport.accept("Battle.net DNS lookup is still running. Continuing launch.");
    }

    private String awaitStartupLookup(long timeoutMs) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        updateNetwork();
        while (connectivity != null && startupDnsResult == null) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) break;
            TimeUnit.NANOSECONDS.timedWait(this, remaining);
        }
        if (connectivity == null) throw new InterruptedException("Windows session closed");
        return startupDnsResult;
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

    static int resolveStorefrontServices(Lookup lookup, StringBuilder entries) {
        return resolveServices(lookup, entries, STOREFRONT_SERVICES);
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
            sessionReport.accept(message);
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
        notifyAll();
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
