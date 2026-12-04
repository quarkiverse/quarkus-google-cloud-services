package io.quarkiverse.googlecloudservices.pubsub.deployment;

import io.quarkiverse.googlecloudservices.pubsub.push.FunctionsPushServerAddressProvider;
import io.quarkiverse.googlecloudservices.pubsub.push.PubSubPushBuildTimeConfig;
import io.quarkiverse.googlecloudservices.pubsub.push.PubSubPushFunctionHandler;
import io.quarkus.arc.deployment.AdditionalBeanBuildItem;
import io.quarkus.deployment.annotations.BuildProducer;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.builditem.FeatureBuildItem;

public class PubSubPushFunctionsBuildSteps {
    protected static final String FEATURE = "google-cloud-pubsub-push-google-cloud-functions";

    @BuildStep
    public FeatureBuildItem feature() {
        return new FeatureBuildItem(FEATURE);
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
                .addBeanClasses(PubSubPushFunctionHandler.class, FunctionsPushServerAddressProvider.class)
                .build());
    }
}
