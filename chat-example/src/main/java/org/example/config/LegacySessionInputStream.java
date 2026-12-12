package org.example.config;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InvalidClassException;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectStreamClass;
import java.io.ObjectStreamField;
import java.util.Map;
import java.util.Set;

import org.example.model.ChatLogin;
import org.example.model.ChatUser;

final class LegacySessionInputStream extends ObjectInputStream {
    static final String LEGACY_TYPE_PREFIX = "org.example.service.ChatLoginService$";
    private static final Map<String, Class<?>> MOVED_TYPES = Map.of(
            LEGACY_TYPE_PREFIX + "Login", ChatLogin.class,
            LEGACY_TYPE_PREFIX + "User", ChatUser.class);
    private static final Set<Class<?>> LEGACY_TYPES = Set.of(
            String.class, Integer.class, Long.class, Number.class, ChatLogin.class, ChatUser.class);

    LegacySessionInputStream(byte[] bytes) throws IOException {
        super(new ByteArrayInputStream(bytes));
        setObjectInputFilter(LegacySessionInputStream::legacyType);
    }

    static Class<?> replacementFor(String name) {
        return name == null ? null : MOVED_TYPES.get(name);
    }

    @Override
    protected ObjectStreamClass readClassDescriptor() throws IOException, ClassNotFoundException {
        ObjectStreamClass original = super.readClassDescriptor();
        Class<?> moved = replacementFor(original.getName());
        if (moved == null) {
            return original;
        }

        ObjectStreamClass replacement = ObjectStreamClass.lookup(moved);
        ObjectStreamField[] originalFields = original.getFields();
        ObjectStreamField[] replacementFields = replacement.getFields();
        if (original.getSerialVersionUID() != replacement.getSerialVersionUID()
                || originalFields.length != replacementFields.length) {
            throw new InvalidClassException(original.getName(), "Incompatible Redis session class");
        }
        for (int index = 0; index < originalFields.length; index++) {
            ObjectStreamField oldField = originalFields[index];
            ObjectStreamField newField = replacementFields[index];
            if (!oldField.getName().equals(newField.getName()) || oldField.getTypeCode() != newField.getTypeCode()) {
                throw new InvalidClassException(original.getName(), "Incompatible Redis session field");
            }
        }
        return replacement;
    }

    private static ObjectInputFilter.Status legacyType(ObjectInputFilter.FilterInfo info) {
        Class<?> type = info.serialClass();
        if (type == null) {
            return ObjectInputFilter.Status.UNDECIDED;
        }
        return LEGACY_TYPES.contains(type) ? ObjectInputFilter.Status.ALLOWED : ObjectInputFilter.Status.REJECTED;
    }
}
