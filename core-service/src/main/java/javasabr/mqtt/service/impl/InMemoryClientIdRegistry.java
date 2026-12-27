package javasabr.mqtt.service.impl;

import java.util.BitSet;
import java.util.UUID;
import javasabr.mqtt.base.util.ReactorUtils;
import javasabr.mqtt.service.ClientIdRegistry;
import javasabr.rlib.collections.dictionary.Dictionary;
import javasabr.rlib.collections.dictionary.DictionaryFactory;
import javasabr.rlib.collections.dictionary.LockableRefToRefDictionary;
import javasabr.rlib.collections.dictionary.MutableRefToRefDictionary;
import javasabr.rlib.collections.operation.LockableOperations;
import lombok.AccessLevel;
import lombok.experimental.FieldDefaults;
import reactor.core.publisher.Mono;

@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class InMemoryClientIdRegistry implements ClientIdRegistry {

  private static final Object CLIENT_ID_VALUE = new Object();
  private static final int MAX_GENERATION_ATTEMPTS = 100;

  LockableRefToRefDictionary<String, Object> clientIdRegistry;
  LockableOperations<LockableRefToRefDictionary<String, Object>> clientIdOps;
  BitSet availableCharSet;

  int maxClientIdLength;

  public InMemoryClientIdRegistry(String availableChars, int maxClientIdLength) {
    this.maxClientIdLength = maxClientIdLength;
    this.clientIdRegistry = DictionaryFactory.stampedLockBasedRefToRefDictionary();
    this.clientIdOps = clientIdRegistry.operations();
    this.availableCharSet = new BitSet();
    for (char ch : availableChars.toCharArray()) {
      availableCharSet.set(ch, true);
    }
  }

  @Override
  public Mono<Boolean> register(String clientId) {
    if (!validate(clientId)) {
      return ReactorUtils.MONO_FALSE;
    } else {
      Object marker = clientIdOps.getInWriteLock(
          clientId, 
          CLIENT_ID_VALUE,
          MutableRefToRefDictionary::put);
      return marker == null ? ReactorUtils.MONO_TRUE : ReactorUtils.MONO_FALSE;
    }
  }

  @Override
  public Mono<Boolean> unregister(String clientId) {
    Object marker = clientIdOps.getInWriteLock(clientId, MutableRefToRefDictionary::remove);
    return marker != null ? ReactorUtils.MONO_TRUE : ReactorUtils.MONO_FALSE;
  }

  @Override
  public boolean validate(String clientId) {
    if (clientId.length() > maxClientIdLength) {
      return false;
    }
    for (int i = 0, length = clientId.length(); i < length; i++) {
      if (!availableCharSet.get(clientId.charAt(i))) {
        return false;
      }
    }
    return true;
  }

  @Override
  public Mono<String> generate() {
    String clientId = UUID.randomUUID().toString();
    long stamp = clientIdRegistry.readLock();
    try {
      for (int attempt = 0; attempt < MAX_GENERATION_ATTEMPTS; attempt++) {
        if (!clientIdRegistry.containsKey(clientId)) {
          return Mono.just(clientId);
        }
        clientId = UUID.randomUUID().toString();
      }
      return Mono.error(new IllegalStateException("Can't generate new client id"));
    } finally {
      clientIdRegistry.readUnlock(stamp);
    }
  }
}
