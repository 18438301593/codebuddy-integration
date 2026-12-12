package org.example.model;

import java.io.Serial;
import java.io.Serializable;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Value;

@Value
public class ChatUser implements Serializable {
    @Serial
    private static final long serialVersionUID = 0L;

    String employeeId;
    String name;

    @JsonCreator
    public ChatUser(@JsonProperty("employeeId") String employeeId, @JsonProperty("name") String name) {
        this.employeeId = employeeId;
        this.name = name;
    }
}
