package com.diagramio.infrastructure.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

@FunctionalInterface
public interface SecurityErrorWriter {
    void write(HttpServletRequest request, HttpServletResponse response, int status, String message)
            throws IOException;
}