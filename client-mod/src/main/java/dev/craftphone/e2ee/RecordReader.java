package dev.craftphone.e2ee;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.TypeAdapter;
import com.google.gson.TypeAdapterFactory;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;

/** Reads records: the Gson of Minecraft before 1.19.3 can write them, but not read them back. */
final class RecordReader implements TypeAdapterFactory {
    @Override public <T> TypeAdapter<T> create(Gson gson, TypeToken<T> type) {
        Class<? super T> raw = type.getRawType();
        if (!raw.isRecord()) return null;
        TypeAdapter<T> writer = gson.getDelegateAdapter(this, type);
        return new TypeAdapter<>() {
            @Override public void write(JsonWriter out, T value) throws IOException { writer.write(out, value); }

            @Override public T read(JsonReader in) throws IOException {
                if (in.peek() == JsonToken.NULL) { in.nextNull(); return null; }
                JsonObject json = gson.getAdapter(JsonObject.class).read(in);
                RecordComponent[] parts = raw.getRecordComponents();
                Object[] values = new Object[parts.length];
                for (int i = 0; i < parts.length; i++) {
                    JsonElement e = json.get(parts[i].getName());
                    if (e == null && parts[i].getType().isPrimitive()) throw new JsonParseException("no " + parts[i].getName());
                    values[i] = e == null ? null : gson.getAdapter(TypeToken.get(parts[i].getGenericType())).fromJsonTree(e);
                }
                try {
                    Constructor<?> make = raw.getDeclaredConstructor(Arrays.stream(parts).map(RecordComponent::getType).toArray(Class<?>[]::new));
                    make.setAccessible(true);
                    @SuppressWarnings("unchecked") T made = (T) make.newInstance(values);
                    return made;
                } catch (ReflectiveOperationException e) { throw new JsonParseException(e); }
            }
        };
    }
}
