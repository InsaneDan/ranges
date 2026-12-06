package com.training.ranges.config

import org.springframework.context.annotation.Configuration
import org.springframework.core.io.support.ResourceRegion
import org.springframework.http.MediaType
import org.springframework.http.converter.HttpMessageConverters
import org.springframework.http.converter.ResourceRegionHttpMessageConverter
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import java.lang.reflect.Type

@Configuration
class RangeConverterConfig : WebMvcConfigurer {

    override fun configureMessageConverters(builder: HttpMessageConverters.ServerBuilder) {
        builder.addCustomConverter(regionConverter())
    }

    private fun regionConverter(): ResourceRegionHttpMessageConverter {
        return object : ResourceRegionHttpMessageConverter() {
            override fun canWrite(type: Type?, clazz: Class<*>?, mediaType: MediaType?): Boolean {
                return (clazz != null && ResourceRegion::class.java.isAssignableFrom(clazz))
                    || super.canWrite(type, clazz, mediaType)
            }
        }
    }
}
