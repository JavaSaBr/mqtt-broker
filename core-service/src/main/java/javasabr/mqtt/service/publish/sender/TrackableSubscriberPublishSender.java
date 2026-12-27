package javasabr.mqtt.service.publish.sender;

import javasabr.mqtt.model.MqttProtocolErrors;
import javasabr.mqtt.model.MqttUser;
import javasabr.mqtt.model.message.MqttMessageType;
import javasabr.mqtt.model.message.TrackableMqttMessage;
import javasabr.mqtt.model.publish.IncomingPublish;
import javasabr.mqtt.model.publish.OutgoingPublish;
import javasabr.mqtt.model.publish.Publish;
import javasabr.mqtt.model.publish.TrackableSimpleOutgoingPublish;
import javasabr.mqtt.model.reason.code.DisconnectReasonCode;
import javasabr.mqtt.model.session.MqttSession;
import javasabr.mqtt.model.session.PublishRetryer;
import javasabr.mqtt.model.session.TrackableMessageCallback;
import javasabr.mqtt.model.session.TrackedMessageMeta;
import javasabr.mqtt.network.impl.ExternalNetworkMqttUser;
import javasabr.mqtt.network.message.out.MqttOutMessage;
import javasabr.mqtt.service.MessageOutFactoryService;
import javasabr.mqtt.service.publish.IncomingPublishStorage;
import javasabr.mqtt.service.publish.exception.UnknownPublishStorageException;
import javasabr.rlib.collections.array.IntArray;
import lombok.AccessLevel;
import lombok.CustomLog;
import lombok.experimental.FieldDefaults;
import org.jspecify.annotations.Nullable;

@CustomLog
@FieldDefaults(level = AccessLevel.PROTECTED, makeFinal = true)
public abstract class TrackableSubscriberPublishSender extends
    AbstractSubscriberPublishSender<ExternalNetworkMqttUser> {
  
  TrackableMessageCallback<OutgoingPublish> trackableMessageCallback;
  PublishRetryer publishRetryer;

  protected TrackableSubscriberPublishSender(
      MessageOutFactoryService messageOutFactoryService,
      IncomingPublishStorage incomingPublishStorage) {
    super(ExternalNetworkMqttUser.class, messageOutFactoryService, incomingPublishStorage);
    this.trackableMessageCallback = this::handleReceivedTrackableMessage;
    this.publishRetryer = this::retrySending;
  }

  @Nullable
  @Override
  protected OutgoingPublish buildOutgoingPublish(
      ExternalNetworkMqttUser user, 
      MqttSession session, 
      IncomingPublish incomingPublish) {
    return new TrackableSimpleOutgoingPublish(
        incomingPublish,
        // generate new uniq message id for specific user
        session.generateMessageId(),
        false,
        incomingPublish.retained(),
        qos(),
        IntArray.EMPTY);
  }

  @Override
  protected final void sendToSubscriberImpl(
      ExternalNetworkMqttUser user, 
      MqttSession session, 
      OutgoingPublish outgoingPublish) {
    // register message id
    session
        .outMessageTracker()
        .add(outgoingPublish.messageId(), MqttMessageType.PUBLISH);
    // register callback and retrier
    session
        .outgoingProcessingPublishes()
        .register(outgoingPublish, trackableMessageCallback, publishRetryer);
    super.sendToSubscriberImpl(user, session, outgoingPublish);
  }

  protected final boolean handleReceivedTrackableMessage(
      MqttUser user, 
      MqttSession session,
      TrackableMqttMessage message,
      OutgoingPublish outgoingPublish) {
    int messageId = message.messageId();
    TrackedMessageMeta trackedMessageMeta = session
        .outMessageTracker()
        .stored(messageId);
    return handleReceivedTrackableMessageImpl(
        expectedUserType.cast(user),
        session, 
        message,
        trackedMessageMeta, 
        outgoingPublish);
  }

  protected abstract boolean handleReceivedTrackableMessageImpl(
      ExternalNetworkMqttUser user,
      MqttSession session,
      TrackableMqttMessage message,
      @Nullable TrackedMessageMeta trackedMessageMeta,
      OutgoingPublish outgoingPublish);

  protected final void retrySending(MqttUser user, MqttSession session, Publish publish) {
    if (!(publish instanceof OutgoingPublish outgoingPublish)) {
      throw new IllegalArgumentException("Unexpected publish type:[%s]".formatted(publish));
    }
    ExternalNetworkMqttUser networkMqttUser = expectedUserType.cast(user);
    String clientId = networkMqttUser.clientId();
    int messageId = publish.messageId();
    TrackedMessageMeta trackedMessageMeta = session
        .outMessageTracker()
        .stored(messageId);
    if (trackedMessageMeta == null) {
      log.warn(clientId, messageId, "[%s] No any stored information for messageId:[%d]"::formatted);
    } else if (trackedMessageMeta.messageType() != MqttMessageType.PUBLISH) {
      log.warn(clientId, trackedMessageMeta, messageId,
          "[%s] Not expected tracked message meta:[%s] for messageId:[%d]"::formatted);
    } else {
      log.debug(clientId, messageId, "[%s] Retry to deliver publish:[%s]"::formatted);
      send(networkMqttUser, outgoingPublish.withDuplicated());
    }
  }

  protected void handleNotExpectedFlowState(
      ExternalNetworkMqttUser user,
      MqttMessageType trackedMessageType,
      MqttMessageType expectedTrackedMessageType,
      OutgoingPublish outgoingPublish) {
    tryToDecrementConsumerCount(user, outgoingPublish);
    String reason = MqttProtocolErrors.UNEXPECTED_FLOW_STATE.formatted(
        trackedMessageType,
        expectedTrackedMessageType);
    MqttOutMessage reasonMessage =  messageOutFactoryService
        .resolveFactory(user)
        .newDisconnect(user, DisconnectReasonCode.PROTOCOL_ERROR, reason);
    user.closeWithReason(reasonMessage);
  }

  protected void handleNotExpectedResponseMessage(
      ExternalNetworkMqttUser user,
      TrackableMqttMessage receivedMessage,
      MqttMessageType expectedMessageType,
      OutgoingPublish outgoingPublish) {
    tryToDecrementConsumerCount(user, outgoingPublish);
    String reason = MqttProtocolErrors.UNEXPECTED_RESPONSE_MESSAGE.formatted(
        receivedMessage.messageType(),
        expectedMessageType);
    MqttOutMessage reasonMessage = messageOutFactoryService
        .resolveFactory(user)
        .newDisconnect(user, DisconnectReasonCode.PROTOCOL_ERROR, reason);
    user.closeWithReason(reasonMessage);
  }
  
  private void tryToDecrementConsumerCount(MqttUser user, OutgoingPublish outgoingPublish) {
    try {
      incomingPublishStorage.decrementConsumerCount(outgoingPublish.source(), 1);
    } catch (UnknownPublishStorageException ex) {
      log.error(user.clientId(), outgoingPublish.source().id(),
          "[%s] Outgoing message:[%s] doesn't exist"::formatted);
    }
  }
}
