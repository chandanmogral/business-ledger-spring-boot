package com.loctell.businessledger.server.shared.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties({SecurityProperties.class, LocalOnlyBootstrapProperties.class})
public class BusinessLedgerApplicationConfiguration {}