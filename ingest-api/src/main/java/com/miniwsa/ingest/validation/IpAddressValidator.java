package com.miniwsa.ingest.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.regex.Pattern;

/**
 * Checks {@link IpAddress}.
 *
 * <p>It never does a DNS lookup. {@code InetAddress.getByName} resolves hostnames over the network,
 * which would be slow and would let clients make our server send DNS queries. So IPv4 is parsed by
 * hand, and {@code InetAddress} is only used for strings that can only be an IPv6 literal
 * (hex digits, ':' and '.'), which Java parses locally.
 */
public class IpAddressValidator implements ConstraintValidator<IpAddress, String> {

    private static final Pattern IPV6_CHARS = Pattern.compile("[0-9a-fA-F:.]+");

    @Override
    public boolean isValid(String value, ConstraintValidatorContext context) {
        return value == null || value.isBlank() || isIpv4(value) || isIpv6(value);
    }

    /** Four decimal parts from 0 to 255, without leading zeros ("01" could be read as octal). */
    static boolean isIpv4(String value) {
        // -1 keeps empty parts at the end: "1.2.3." gives 4 parts, the last one empty, and is rejected below.
        String[] parts = value.split("\\.", -1);
        if (parts.length != 4) {
            return false;
        }
        for (String part : parts) {
            // At most 3 digits, so parseInt below can't fail or overflow. Not Character::isDigit: it also accepts the digits
            // of other alphabets, such as the Arabic ones.
            if (part.isEmpty() || part.length() > 3 || !part.chars().allMatch(c -> c >= '0' && c <= '9')) {
                return false;
            }
            if (part.length() > 1 && part.charAt(0) == '0') {
                return false;
            }
            if (Integer.parseInt(part) > 255) {
                return false;
            }
        }
        return true;
    }

    /** Must contain ':' so Java treats it as an IPv6 literal and parses it without DNS. */
    static boolean isIpv6(String value) {
        if (!value.contains(":") || !IPV6_CHARS.matcher(value).matches()) {
            return false;
        }
        try {
            InetAddress.getByName(value);
            return true;
        } catch (UnknownHostException e) {
            return false;
        }
    }
}
