package com.loctell.businessledger.server.notification;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;

import static org.assertj.core.api.Assertions.assertThat;

class LocalNotificationOutboxControllerTest {

  @Test
  void localOutboxControllerIsLocalProfileOnly() throws ClassNotFoundException {
    var scanner = new ClassPathScanningCandidateComponentProvider(false);
    scanner.addIncludeFilter(new AssignableTypeFilter(
        com.loctell.businessledger.server.notification.api.LocalNotificationOutboxController.class));
    for (BeanDefinition def : scanner.findCandidateComponents(
        "com.loctell.businessledger.server.notification.api")) {
      Class<?> type = Class.forName(def.getBeanClassName());
      assertThat(type.getAnnotation(org.springframework.context.annotation.Profile.class).value())
          .containsExactly("local");
    }
  }
}