package com.example.app.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import java.util.concurrent.ThreadPoolExecutor

@Configuration(proxyBeanMethods = false)
class AuthMailExecutorConfiguration {
    @Bean("authMailTaskExecutor")
    fun authMailTaskExecutor(properties: AuthProperties): ThreadPoolTaskExecutor =
        ThreadPoolTaskExecutor().apply {
            corePoolSize = properties.mailTaskThreads
            maxPoolSize = properties.mailTaskThreads
            queueCapacity = properties.mailTaskQueueCapacity
            setThreadNamePrefix(properties.mailTaskThreadNamePrefix)
            setRejectedExecutionHandler(ThreadPoolExecutor.AbortPolicy())
            setWaitForTasksToCompleteOnShutdown(true)
            setAwaitTerminationSeconds(properties.mailTaskShutdownAwaitSeconds)
        }
}
