package io.quarkiverse.googlecloudservices.pubsub.deployment;

import io.quarkiverse.googlecloudservices.pubsub.*;
import io.quarkiverse.googlecloudservices.pubsub.push.*;
import io.quarkus.arc.deployment.AdditionalBeanBuildItem;
import io.quarkus.deployment.annotations.BuildProducer;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.builditem.FeatureBuildItem;
import io.quarkus.deployment.builditem.nativeimage.ReflectiveClassBuildItem;

public class PubSubBuildSteps {
    protected static final String FEATURE = "google-cloud-pubsub";

    @BuildStep
    public FeatureBuildItem feature() {
        return new FeatureBuildItem(FEATURE);
    }

    @BuildStep
    public AdditionalBeanBuildItem producer() {
        return new AdditionalBeanBuildItem(QuarkusPubSub.class, PubSubProducer.class);
    }

    @BuildStep
    public void setupPush(BuildProducer<AdditionalBeanBuildItem> additionalBeans,
            PubSubPushBuildTimeConfig config) {
        if (!config.enabled()) {
            return;
        }

        additionalBeans.produce(AdditionalBeanBuildItem
                .builder()
                .setUnremovable()
                .addBeanClasses(
                        PubSubPushManager.class,
                        GoogleTokenVerifier.class,
                        MessageDispatcher.class)
                .build());
    }

    @BuildStep
    public ReflectiveClassBuildItem registerPubSubNative() {
        return ReflectiveClassBuildItem.builder(PubSubMessageJson.class, PubSubMessageJson.MessageJson.class)
                .fields(true)
                .constructors(true)
                .methods(true)
                .reason("Used by serialization")
                .serialization()
                .build();
    }

}
