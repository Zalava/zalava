package org.zalava.packaging;

import io.undertow.Handlers;
import io.undertow.Undertow;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;
import io.undertow.websockets.core.AbstractReceiveListener;
import io.undertow.websockets.core.BufferedTextMessage;
import io.undertow.websockets.core.WebSocketChannel;
import io.undertow.websockets.core.WebSockets;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Loopback Home Assistant REST and WebSocket fixture for packaged-host Chat. */
final class HomeAssistantDiscoveryFixture implements AutoCloseable {
  private static final JsonMapper JSON = new JsonMapper();
  private static final String STATES =
      """
      [
        {"entity_id":"light.room","state":"off","attributes":{"friendly_name":"Room light"}},
        {"entity_id":"light.denied","state":"off","attributes":{"friendly_name":"Room light"}},
        {"entity_id":"light.other_area","state":"on","attributes":{"friendly_name":"Room light"}}
      ]
      """;
  private final Undertow server;
  private final String token;
  private final AtomicInteger stateLists = new AtomicInteger();
  private final AtomicInteger serviceLists = new AtomicInteger();
  private final List<JsonNode> actionRequests = new CopyOnWriteArrayList<>();
  private volatile String effect = "warm";
  private volatile String roomState = "off";

  HomeAssistantDiscoveryFixture(String token) {
    this.token = token;
    var websocket =
        Handlers.websocket(
            (exchange, channel) -> {
              channel
                  .getReceiveSetter()
                  .set(
                      new AbstractReceiveListener() {
                        private boolean authorized;

                        @Override
                        protected void onFullTextMessage(
                            WebSocketChannel socket, BufferedTextMessage text) {
                          JsonNode command = JSON.readTree(text.getData());
                          if (!authorized) {
                            authorized =
                                "auth".equals(command.path("type").asString())
                                    && token.equals(command.path("access_token").asString());
                            send(socket, Map.of("type", authorized ? "auth_ok" : "auth_invalid"));
                            return;
                          }
                          Object result =
                              switch (command.path("type").asString()) {
                                case "config/area_registry/list" ->
                                    List.of(
                                        Map.of("area_id", "living_room", "name", "Living room"));
                                case "extract_from_target" ->
                                    command
                                            .path("target")
                                            .path("area_id")
                                            .equals(JSON.valueToTree(List.of("living_room")))
                                        ? Map.of(
                                            "referenced_entities",
                                            List.of(
                                                "light.room",
                                                "light.denied",
                                                "light.registry_only"))
                                        : null;
                                default -> null;
                              };
                          var id = command.path("id").asInt();
                          send(
                              socket,
                              result == null
                                  ? Map.of("id", id, "type", "result", "success", false)
                                  : Map.of(
                                      "id", id, "type", "result", "success", true, "result",
                                      result));
                        }
                      });
              send(channel, Map.of("type", "auth_required"));
              channel.resumeReceives();
            });
    server =
        Undertow.builder()
            .addHttpListener(0, "127.0.0.1")
            .setIoThreads(1)
            .setWorkerThreads(2)
            .setHandler(Handlers.path(this::rest).addExactPath("/api/websocket", websocket))
            .build();
    server.start();
  }

  private void rest(HttpServerExchange exchange) {
    if (!("Bearer " + token).equals(exchange.getRequestHeaders().getFirst(Headers.AUTHORIZATION))) {
      exchange.setStatusCode(401).endExchange();
      return;
    }
    String method = exchange.getRequestMethod().toString();
    if ("GET".equals(method)) {
      switch (exchange.getRequestPath()) {
        case "/api/states" -> {
          stateLists.incrementAndGet();
          respond(exchange, STATES);
        }
        case "/api/services" -> {
          serviceLists.incrementAndGet();
          respond(
              exchange,
              """
              [{"domain":"light","services":{
                "turn_on":{"target":{},"fields":{
                  "effect":{"selector":{"select":{"options":[{"label":"Warm scene","value":"%s"}]}}}
                }},
                "turn_off":{"target":{},"fields":{}}
              }}]
              """
                  .formatted(effect));
        }
        case "/api/states/light.room" ->
            respond(
                exchange,
                JSON.writeValueAsString(Map.of("entity_id", "light.room", "state", roomState)));
        case "/api/states/light.offline" ->
            respond(
                exchange,
                """
                {"entity_id":"light.offline","state":"unavailable"}
                """);
        default -> exchange.setStatusCode(404).endExchange();
      }
    } else if ("POST".equals(method)
        && "/api/services/light/turn_on".equals(exchange.getRequestPath())) {
      exchange
          .getRequestReceiver()
          .receiveFullString(
              (request, body) -> {
                JsonNode action = JSON.readTree(body);
                actionRequests.add(action);
                if (action.equals(
                    JSON.valueToTree(Map.of("entity_id", "light.room", "effect", effect)))) {
                  respond(request, "[]");
                } else {
                  request.setStatusCode(400).endExchange();
                }
              });
    } else {
      exchange.setStatusCode(404).endExchange();
    }
  }

  private static void respond(HttpServerExchange exchange, String json) {
    exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "application/json");
    exchange.getResponseSender().send(json);
  }

  int stateLists() {
    return stateLists.get();
  }

  int serviceLists() {
    return serviceLists.get();
  }

  List<JsonNode> actionRequests() {
    return List.copyOf(actionRequests);
  }

  void setEffect(String effect) {
    this.effect = effect;
  }

  void setRoomState(String state) {
    roomState = state;
  }

  String baseUrl() {
    var address = (InetSocketAddress) server.getListenerInfo().getFirst().getAddress();
    return "http://127.0.0.1:" + address.getPort();
  }

  @Override
  public void close() {
    server.stop();
  }

  private static void send(WebSocketChannel socket, Map<String, Object> message) {
    WebSockets.sendText(JSON.writeValueAsString(message), socket, null);
  }
}
