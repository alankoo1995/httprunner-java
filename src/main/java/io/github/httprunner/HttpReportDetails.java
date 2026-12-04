package io.github.httprunner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import okhttp3.Headers;
import okhttp3.HttpUrl;
import okhttp3.Request;
import okhttp3.Response;

import java.util.List;

import static io.github.httprunner.Variables.JSON;

final class HttpReportDetails {
    private HttpReportDetails() {
    }

    static String request(Request request, JsonNode body) {
        HttpUrl url = request.url();
        ObjectNode query = JSON.createObjectNode();
        url.queryParameterNames().forEach(name -> putValues(query, name, url.queryParameterValues(name)));

        ObjectNode details = JSON.createObjectNode();
        details.put("method", request.method());
        details.put("url", url.newBuilder().query(null).fragment(null).build().toString());
        details.set("query", query);
        ObjectNode headers = headers(request.headers());
        if (request.body() != null && request.body().contentType() != null && !headers.has("Content-Type")) {
            headers.put("Content-Type", request.body().contentType().toString());
        }
        details.set("headers", headers);
        if (body != null) {
            details.set("body", body);
        }
        return details.toPrettyString();
    }

    static ObjectNode response(Response response) {
        ObjectNode headers = headers(response.headers());
        ObjectNode details = JSON.createObjectNode();
        details.put("status_code", response.code());
        details.put("status_message", response.message());
        details.put("protocol", response.protocol().toString());
        details.set("headers", headers);
        return details;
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
