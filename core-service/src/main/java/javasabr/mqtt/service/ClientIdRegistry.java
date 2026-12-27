package javasabr.mqtt.service;

import reactor.core.publisher.Mono;

public interface ClientIdRegistry {

  /**
   * @return async true if registration using the clientId was successful.
   */
  Mono<Boolean> register(String clientId);

  Mono<Boolean> unregister(String clientId);

  boolean validate(String clientId);

  Mono<String> generate();
}
