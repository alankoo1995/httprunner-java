package io.github.httprunner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import okhttp3.Cookie;
import okhttp3.Headers;
import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.Response;

import java.util.List;

import static io.github.httprunner.Variables.JSON;

final class HttpReportDetails {
    private HttpReportDetails() {
    }

    static String request(Request request, JsonNode body, ReportRedaction redaction) {
        rememberRequestCredentials(request, redaction);
        HttpUrl url = request.url();
        ObjectNode query = JSON.createObjectNode();
        url.queryParameterNames().forEach(name -> putValues(query, name, url.queryParameterValues(name)));
        redaction.rememberFields(query);

        HttpUrl.Builder safeUrl = url.newBuilder().username("").password("").query(null).fragment(null);
        List<String> segments = url.pathSegments();
        for (int index = 0; index < segments.size(); index++) {
            String segment = segments.get(index);
            String safeSegment = redaction.text(segment);
            if (!segment.equals(safeSegment)) {
                safeUrl.setPathSegment(index, safeSegment);
            }
        }

        ObjectNode details = JSON.createObjectNode();
        details.put("method", request.method());
        details.put("url", safeUrl.toString());
        details.set("query", query);
        ObjectNode headers = headers(request.headers());
        if (request.body() != null && request.body().contentType() != null && !headers.has("Content-Type")) {
            headers.put("Content-Type", request.body().contentType().toString());
        }
        details.set("headers", headers);
        if (body != null) {
            details.set("body", body);
        }
        return redaction.redact(details).toPrettyString();
    }

    static ObjectNode response(Response response, ReportRedaction redaction) {
        ObjectNode headers = headers(response.headers());
        redaction.rememberFields(headers);
        for (Cookie cookie : Cookie.parseAll(response.request().url(), response.headers())) {
            redaction.remember("cookie", JSON.getNodeFactory().textNode(cookie.value()));
        }
        ObjectNode details = JSON.createObjectNode();
        details.put("status_code", response.code());
        details.put("status_message", response.message());
        details.put("protocol", response.protocol().toString());
        details.set("headers", headers);
        return details;
    }

    private static void rememberRequestCredentials(Request request, ReportRedaction redaction) {
        redaction.remember("password", JSON.getNodeFactory().textNode(request.url().password()));
        for (String header : new String[] {"Authorization", "Proxy-Authorization"}) {
            for (String value : request.headers(header)) {
                int separator = value.indexOf(' ');
                if (separator >= 0) {
                    redaction.remember(header, JSON.getNodeFactory().textNode(value.substring(separator + 1).trim()));
                }
            }
        }
        for (String header : request.headers("Cookie")) {
            for (String cookie : header.split(";")) {
                int separator = cookie.indexOf('=');
                if (separator >= 0) {
                    redaction.remember("cookie", JSON.getNodeFactory().textNode(cookie.substring(separator + 1).trim()));
                }
            }
        }
    }

    private static ObjectNode headers(Headers headers) {
        ObjectNode values = JSON.createObjectNode();
        headers.names().forEach(name -> putValues(values, canonicalHeader(name), headers.values(name)));
        return values;
    }

    static String canonicalHeader(String name) {
        StringBuilder canonical = new StringBuilder(name.length());
        boolean upper = true;
        for (char character : name.toCharArray()) {
            canonical.append(upper ? Character.toUpperCase(character) : Character.toLowerCase(character));
            upper = character == '-';
        }
        return canonical.toString();
    }

    private static void putValues(ObjectNode fields, String name, List<String> values) {
        fields.set(name, values.size() == 1 ? JSON.getNodeFactory().textNode(values.get(0)) : JSON.valueToTree(values));
    }
}
