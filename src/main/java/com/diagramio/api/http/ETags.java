package com.diagramio.api.http;

import com.diagramio.domain.exception.InvalidInputException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.CacheControl;

/** Minimal HTTP ETag helpers for diagram conditional GET (304) and PUT If-Match (412). */
public final class ETags {

    public static final CacheControl PRIVATE_NO_CACHE = CacheControl.noCache().cachePrivate();
    public static final String SHARE_TOKEN_HEADER = "X-Share-Token";

    private static final Pattern STRONG_DIAGRAM_ETAG = Pattern.compile("^\"v([1-9][0-9]*)\"$");

    private ETags() {
    }

    public static String forDiagram(int version) {
        return "\"v" + version + "\"";
    }

    /** Matches If-None-Match using weak comparison (handles W/ prefix from gzip proxies, lists, and *). */
    public static boolean matchesIfNoneMatch(String header, String currentEtag) {
        if (header == null || header.isBlank() || currentEtag == null) {
            return false;
        }
        for (String part : header.split(",")) {
            String token = part.trim();
            if ("*".equals(token)) {
                return true;
            }
            if (token.startsWith("W/")) {
                token = token.substring(2);
            }
            if (token.equals(currentEtag)) {
                return true;
            }
        }
        return false;
    }

    /** Reconciles optional If-Match strong ETag and legacy JSON body version for PUT /diagrams/{id}. */
    public static int resolveUpdateVersion(String ifMatch, Integer bodyVersion) {
        if (ifMatch == null) {
            if (bodyVersion == null) {
                throw new InvalidInputException("Either If-Match header or request body version is required");
            }
            return bodyVersion;
        }
        Matcher matcher = STRONG_DIAGRAM_ETAG.matcher(ifMatch.trim());
        if (!matcher.matches()) {
            throw new InvalidInputException("Invalid If-Match header format; expected strong ETag like \"v1\"");
        }
        int headerVersion;
        try {
            headerVersion = Integer.parseInt(matcher.group(1));
        } catch (NumberFormatException _) {
            throw new InvalidInputException("Invalid If-Match header format; expected strong ETag like \"v1\"");
        }
        if (bodyVersion != null && !bodyVersion.equals(headerVersion)) {
            throw new InvalidInputException("If-Match header does not match request body version");
        }
        return headerVersion;
    }
}
