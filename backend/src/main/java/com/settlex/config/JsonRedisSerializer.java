package com.settlex.config;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.data.redis.serializer.SerializationException;

import java.nio.charset.StandardCharsets;

/**
 * Redis value serializer that stores the concrete class name together with the JSON body.
 *
 * <p>Stored format: {@code fully.qualified.ClassName\n{json}}. This avoids Jackson polymorphic
 * typing pitfalls for Java records and makes cached DTOs readable and debuggable in Redis.</p>
 */
public class JsonRedisSerializer implements RedisSerializer<Object> {

    private final ObjectMapper mapper;

    public JsonRedisSerializer() {
        this.mapper = JsonMapper.builder()
                .addModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .build();
    }

    @Override
    public byte[] serialize(Object value) throws SerializationException {
        if (value == null) {
            return null;
        }
        try {
            String payload = value.getClass().getName() + "\n" + mapper.writeValueAsString(value);
            return payload.getBytes(StandardCharsets.UTF_8);
        } catch (JsonProcessingException ex) {
            throw new SerializationException("Cannot serialize cache value: " + ex.getMessage(), ex);
        }
    }

    @Override
    public Object deserialize(byte[] bytes) throws SerializationException {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        String payload = new String(bytes, StandardCharsets.UTF_8);
        int separator = payload.indexOf('\n');
        if (separator <= 0) {
            throw new SerializationException("Invalid cached value: missing class header");
        }
        String className = payload.substring(0, separator);
        String json = payload.substring(separator + 1);
        try {
            Class<?> type = Class.forName(className);
            return mapper.readValue(json, type);
        } catch (ClassNotFoundException | JsonProcessingException ex) {
            throw new SerializationException("Cannot deserialize cached value: " + ex.getMessage(), ex);
        }
    }
}
