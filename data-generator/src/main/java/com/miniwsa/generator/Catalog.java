package com.miniwsa.generator;

import com.miniwsa.domain.Action;
import com.miniwsa.domain.Category;
import com.miniwsa.domain.Severity;

import java.util.List;
import java.util.Map;

/**
 * The values generated events are made of, chosen to look like real WAF logs. Every value is listed explicitly (no
 * {@code Action.values()}), so a value added to an enum for the server's own use never leaks into what a client sends.
 */
final class Catalog {

    private Catalog() {
    }

    /** A WAF rule, with the severity it always fires with and the requests it typically fires on. */
    record RuleTemplate(String id, String name, String message, Severity severity, Category category,
                        List<Target> targets) {
    }

    /** A request a rule fires on: method and path. */
    record Target(String method, String path) {
    }

    /** Where a request comes from. The city may be missing, as in real logs. */
    record Location(String country, String city) {
    }

    // The requests that rules fire on. The login and admin ones also get the sensitive-path points when scored.
    private static final Target LOGIN = new Target("POST", "/api/v1/login");
    private static final Target ADMIN_LOGIN = new Target("POST", "/admin/login");
    private static final Target SEARCH = new Target("GET", "/search");
    private static final Target PRODUCTS = new Target("GET", "/api/v1/products");
    private static final Target COMMENTS = new Target("POST", "/api/v1/comments");
    private static final Target USERS = new Target("GET", "/api/v1/users");
    private static final Target ADMIN_EXPORT = new Target("GET", "/admin/export");
    private static final Target HOME = new Target("GET", "/");
    private static final Target CHECKOUT = new Target("POST", "/checkout");

    /** IDs and names in the style of the OWASP Core Rule Set, two or so per category. */
    static final List<RuleTemplate> RULES = List.of(
            new RuleTemplate("950001", "SQL_INJECTION", "SQL Injection Attack Detected",
                    Severity.CRITICAL, Category.INJECTION, List.of(LOGIN, SEARCH, PRODUCTS, ADMIN_LOGIN)),
            new RuleTemplate("932100", "COMMAND_INJECTION", "Remote Command Execution: Unix Command Injection",
                    Severity.CRITICAL, Category.INJECTION, List.of(SEARCH, ADMIN_EXPORT)),
            new RuleTemplate("941100", "XSS_LIBINJECTION", "XSS Attack Detected via libinjection",
                    Severity.HIGH, Category.XSS, List.of(SEARCH, COMMENTS)),
            new RuleTemplate("941160", "XSS_HTML_INJECTION", "NoScript XSS InjectionChecker: HTML Injection",
                    Severity.MEDIUM, Category.XSS, List.of(COMMENTS)),
            new RuleTemplate("920270", "INVALID_CHARACTER", "Invalid character in request",
                    Severity.MEDIUM, Category.PROTOCOL_VIOLATION, List.of(HOME, PRODUCTS)),
            new RuleTemplate("920350", "HOST_HEADER_IP", "Host header is a numeric IP address",
                    Severity.LOW, Category.PROTOCOL_VIOLATION, List.of(HOME)),
            new RuleTemplate("951120", "SQL_ERROR_LEAKAGE", "SQL Information Leakage",
                    Severity.HIGH, Category.DATA_LEAKAGE, List.of(USERS, ADMIN_EXPORT)),
            new RuleTemplate("953100", "PHP_SOURCE_LEAKAGE", "PHP Information Leakage",
                    Severity.MEDIUM, Category.DATA_LEAKAGE, List.of(PRODUCTS)),
            new RuleTemplate("913100", "SCANNER_DETECTED", "Found User-Agent associated with security scanner",
                    Severity.HIGH, Category.BOT, List.of(HOME, ADMIN_LOGIN, USERS)),
            new RuleTemplate("913101", "SCRAPER_DETECTED", "Found User-Agent associated with scripting/generic HTTP client",
                    Severity.LOW, Category.BOT, List.of(PRODUCTS, SEARCH)),
            new RuleTemplate("912100", "DOS_BURST", "Denial of Service (DoS) attack identified",
                    Severity.CRITICAL, Category.DOS, List.of(HOME, CHECKOUT)),
            new RuleTemplate("970100", "RATE_LIMIT_LOGIN", "Rate limit exceeded on login",
                    Severity.MEDIUM, Category.RATE_LIMIT, List.of(LOGIN, ADMIN_LOGIN)),
            new RuleTemplate("970200", "RATE_LIMIT_API", "Rate limit exceeded on API",
                    Severity.LOW, Category.RATE_LIMIT, List.of(PRODUCTS, USERS)));

    /** Actions with how often they occur: a WAF mostly denies what it's sure about. */
    static final Map<Action, Integer> ACTION_WEIGHTS = Map.of(Action.DENY, 50, Action.ALERT, 30, Action.MONITOR, 20);

    static final List<String> POLICIES = List.of("pol_web1", "pol_api1", "pol_strict");

    static final List<String> HOSTNAMES = List.of("www.example.com", "api.example.com", "shop.example.net");

    // Two kinds of user agents: normal browsers, and the tools that scanners and bots use.
    static final List<String> BROWSER_AGENTS = List.of(
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64)",
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 14_5) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Safari/605.1.15",
            "Mozilla/5.0 (X11; Linux x86_64; rv:128.0) Gecko/20100101 Firefox/128.0",
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148");

    static final List<String> TOOL_AGENTS = List.of(
            "curl/8.7.1", "python-requests/2.32.3", "Go-http-client/1.1", "sqlmap/1.8.5#stable", "Nikto/2.5.0",
            "Scrapy/2.11.2 (+https://scrapy.org)");

    static final List<Location> LOCATIONS = List.of(
            new Location("CN", "Beijing"), new Location("RU", "Moscow"), new Location("US", "Ashburn"),
            new Location("BR", "São Paulo"), new Location("DE", "Frankfurt"), new Location("IN", "Mumbai"),
            new Location("NL", "Amsterdam"), new Location("KR", "Seoul"), new Location("VN", "Hanoi"),
            // The city isn't always known: this one checks that the pipeline copes with it.
            new Location("US", null));

    /*
     * Only reserved ranges, so a generated IP is never someone's real address. Attackers and background use different
     * ones: 6,000 background events in 10 minutes over the 762 documentation addresses is about 8 per IP, and 28% of
     * them would get the repeat-offender bonus (measured). On the large range below, none do, so the bonus marks the
     * attack waves (about 92% of their events) and nothing else.
     */

    /** Attack-wave sources: the documentation ranges (RFC 5737), like the assignment's 203.0.113.42. */
    static final List<String> ATTACKER_PREFIXES = List.of("192.0.2.", "198.51.100.", "203.0.113.");

    /** Background sources: the benchmarking range 198.18.0.0/15 (RFC 2544), 131,072 addresses. */
    static final List<String> BACKGROUND_PREFIXES = List.of("198.18.", "198.19.");

    /** IPv6 background sources: the documentation prefix (RFC 3849). */
    static final String IPV6_PREFIX = "2001:db8::";
}
