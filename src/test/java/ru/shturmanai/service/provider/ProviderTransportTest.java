package ru.shturmanai.service.provider;

import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Локальный TCP-сервер обрывает соединение после получения GET. Провайдер не вызывается. */
class ProviderTransportTest {
    @Test
    void disconnectedGetIsNotAutomaticallyRepeated() throws Exception {
        var requests = new AtomicInteger();
        try (var server = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));
             var executor = Executors.newSingleThreadExecutor()) {
            server.setSoTimeout(8000);
            var received = executor.submit(() -> {
                try {
                    while (true) {
                        try (var socket = server.accept()) {
                            socket.setSoTimeout(2000);
                            var reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
                            for (String line; (line = reader.readLine()) != null && !line.isEmpty(); ) { }
                            requests.incrementAndGet();
                            server.setSoTimeout(1500);
                            // TCP-запрос принят, ответ намеренно отсутствует.
                        }
                    }
                } catch (SocketTimeoutException expected) { }
                return requests.get();
            });
            var client = RestClient.builder().requestFactory(ProviderCallGate.requestFactory(2, 2)).build();
            assertThrows(RestClientException.class, () -> client.get().uri("http://127.0.0.1:" + server.getLocalPort())
                    .retrieve().body(String.class));
            assertEquals(1, received.get(12, TimeUnit.SECONDS));
        }
    }
}
