package javasabr.mqtt.auth.api;

import reactor.core.publisher.Mono;

public interface AuthenticationService {

  /**
   * @return async true if creds is valid
   */
  Mono<Boolean> authenticate(MqttCredentials mqttCredentials);
}
