package io.github.httprunner;

import com.fasterxml.jackson.databind.JsonNode;
import okhttp3.Headers;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.RequestBody;

import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

final class MultipartUpload {
    private MultipartUpload() {
    }

    static RequestBody body(JsonNode fields) {
        MultipartBody.Builder body = new MultipartBody.Builder().setType(MultipartBody.FORM);
        fields.properties().forEach(field -> addPart(body, field.getKey(), Variables.formatGoValue(field.getValue())));
        return body.build();
    }

    private static void addPart(MultipartBody.Builder body, String name, String descriptor) {
        String value = "";
        String filename = "";
        String contentType = "";
        boolean file = false;
        for (String item : descriptor.split(";", -1)) {
            if (item.isEmpty()) {
                continue;
            }
            int separator = item.indexOf('=');
            if (separator < 0) {
                if (item.startsWith("@")) {
                    file = true;
                    value = item.substring(1).replaceAll("^\"+|\"+$", "");
                } else {
                    value = unquoteText(item);
                }
            } else {
                String option = item.substring(0, separator).trim();
                String argument = item.substring(separator + 1).trim();
                if (!argument.isEmpty() && "type".equalsIgnoreCase(option)) {
                    contentType = argument;
                } else if (!argument.isEmpty() && "filename".equalsIgnoreCase(option)) {
                    filename = argument;
                }
            }
        }

        RequestBody payload;
        if (file) {
            Path path = Paths.get(value).toAbsolutePath();
            if (!Files.isRegularFile(path) || !Files.isReadable(path)) {
                throw new IllegalArgumentException("Cannot read upload field " + name + " from " + path);
            }
            if (filename.isEmpty()) {
                filename = path.getFileName().toString();
            }
            if (contentType.isEmpty()) {
                String guessed = URLConnection.guessContentTypeFromName(path.getFileName().toString());
                contentType = guessed == null ? "application/octet-stream" : guessed;
            }
            payload = RequestBody.create(path.toFile(), MediaType.get(contentType));
        } else {
            payload = RequestBody.create(value.getBytes(StandardCharsets.UTF_8), contentType.isEmpty() ? null : MediaType.get(contentType));
        }

        String disposition = "form-data; name=\"" + escape(name) + "\"";
        if (!filename.isEmpty()) {
            disposition += "; filename=\"" + escape(filename) + "\"";
        }
        Headers headers = new Headers.Builder().addUnsafeNonAscii("Content-Disposition", disposition).build();
        body.addPart(headers, payload);
    }

    private static String unquoteText(String value) {
        if (value.startsWith("\"")) {
            value = value.substring(1);
        }
        return value.endsWith("\"") ? value.substring(0, value.length() - 1) : value;
    }

    private static String escape(String value) {
        if (value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
            throw new IllegalArgumentException("Invalid multipart field name or filename");
        }
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
