package org.example.model;

import java.io.Serial;
import java.io.Serializable;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Value;

@Value
public class ChatLogin implements Serializable {
    @Serial
    private static final long serialVersionUID = 0L;

    ChatUser user;
    String token;

    @JsonCreator
    public ChatLogin(@JsonProperty("user") ChatUser user, @JsonProperty("token") String token) {
        this.user = user;
        this.token = token;
    }
}
