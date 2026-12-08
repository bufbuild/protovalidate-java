// Copyright 2023-2026 Buf Technologies, Inc.
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//      http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package build.buf.protovalidate;

import com.google.protobuf.ByteString;
import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.EnumValueDescriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.Descriptors.FieldDescriptor.JavaType;
import com.google.protobuf.UnsafeByteOperations;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * {@link Value} over a plain field value from {@link ValidateMessage#getField}. A null value means
 * the field is unset and reads as its protobuf default.
 */
final class PlainValue implements Value {
  private final FieldDescriptor field;
  private final @Nullable Object value;
  // An element of a repeated field shares the field's descriptor but is a single value.
  private final boolean element;

  PlainValue(FieldDescriptor field, @Nullable Object value, boolean element) {
    this.field = field;
    this.element = element;
    this.value = normalize(value);
    checkType();
  }

  // Converts the alternative Java types getField accepts into the canonical ones, copying a list
  // or map only when an element changes. Identity comparison detects that a conversion happened.
  @SuppressWarnings("ReferenceEquality")
  private @Nullable Object normalize(@Nullable Object raw) {
    if (raw instanceof List && isList()) {
      List<?> list = (List<?>) raw;
      List<@Nullable Object> out = null;
      for (int i = 0; i < list.size(); i++) {
        Object item = list.get(i);
        Object normalized = normalizeElement(field, item);
        if (normalized != item && out == null) {
          out = new ArrayList<>(list.subList(0, i));
        }
        if (out != null) {
          out.add(normalized);
        }
      }
      return out == null ? raw : out;
    }
    if (raw instanceof Map && isMap()) {
      FieldDescriptor valueField = field.getMessageType().findFieldByNumber(2);
      Map<?, ?> map = (Map<?, ?>) raw;
      Map<@Nullable Object, @Nullable Object> out = null;
      for (Map.Entry<?, ?> entry : map.entrySet()) {
        Object normalized = normalizeElement(valueField, entry.getValue());
        if (normalized != entry.getValue() && out == null) {
          out = new LinkedHashMap<>(map);
        }
        if (out != null) {
          out.put(entry.getKey(), normalized);
        }
      }
      return out == null ? raw : out;
    }
    if (isList() || isMap()) {
      // checkType rejects anything other than a List or Map here.
      return raw;
    }
    return normalizeElement(field, raw);
  }

  private @Nullable Object normalizeElement(FieldDescriptor typeField, @Nullable Object item) {
    return item == null ? null : normalizeNonNull(typeField, item);
  }

  private Object normalizeNonNull(FieldDescriptor typeField, Object item) {
    if (typeField.getJavaType() == JavaType.BYTE_STRING) {
      // Validation only reads the bytes, so wrapping instead of copying is safe as long as the
      // caller does not modify them during validation, which getField documents.
      if (item instanceof byte[]) {
        return UnsafeByteOperations.unsafeWrap((byte[]) item);
      }
      if (item instanceof ByteBuffer) {
        return UnsafeByteOperations.unsafeWrap((ByteBuffer) item);
      }
      return item;
    }
    if (typeField.getJavaType() != JavaType.MESSAGE || item instanceof ValidateMessage) {
      return item;
    }
    Descriptor type = typeField.getMessageType();
    if (ValidateMessages.isWrapper(type)) {
      FieldDescriptor valueField = ValidateMessages.requiredField(type, "value");
      Object wrapped = normalizeNonNull(valueField, item);
      requireElement(valueField, wrapped);
      return WellKnownValidateMessage.wrapper(type, valueField, wrapped);
    }
    if (item instanceof Instant && type.getFullName().equals("google.protobuf.Timestamp")) {
      return WellKnownValidateMessage.timestamp(type, (Instant) item);
    }
    if (item instanceof Duration && type.getFullName().equals("google.protobuf.Duration")) {
      return WellKnownValidateMessage.duration(type, (Duration) item);
    }
    return item;
  }

  // Fails here, naming the field, instead of as a ClassCastException in a rule evaluator. Lists
  // and maps are checked whole, because list-level rules read them without wrapping each element.
  private void checkType() {
    if (value == null) {
      return;
    }
    if (isList()) {
      requireType(field, List.class, value);
      for (Object item : (List<?>) value) {
        requireElement(field, item);
      }
    } else if (isMap()) {
      requireType(field, Map.class, value);
      FieldDescriptor keyField = field.getMessageType().findFieldByNumber(1);
      FieldDescriptor valueField = field.getMessageType().findFieldByNumber(2);
      for (Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
        requireElement(keyField, entry.getKey());
        requireElement(valueField, entry.getValue());
      }
    } else {
      requireElement(field, value);
    }
  }

  private void requireElement(FieldDescriptor typeField, @Nullable Object item) {
    if (item == null) {
      throw new IllegalArgumentException(
          "field \"" + field.getFullName() + "\" must not contain null values");
    }
    if (typeField.getJavaType() == JavaType.ENUM && item instanceof EnumValueDescriptor) {
      requireTypeName(
          typeField.getEnumType().getFullName(),
          ((EnumValueDescriptor) item).getType().getFullName());
      return;
    }
    requireType(field, scalarType(typeField), item);
    if (typeField.getJavaType() == JavaType.MESSAGE) {
      Descriptor expected = typeField.getMessageType();
      Descriptor actual = ((ValidateMessage) item).getDescriptorForType();
      // Rules for the declared type would read another type's fields as unset.
      requireTypeName(expected.getFullName(), actual.getFullName());
      // Evaluators read nested messages with the parent schema's field descriptors.
      if (actual != expected) {
        throw new IllegalArgumentException(
            "field \""
                + field.getFullName()
                + "\" holds a "
                + actual.getFullName()
                + " whose descriptor isn't the field's message type; use"
                + " FieldDescriptor.getMessageType() for nested messages");
      }
    }
  }

  private void requireTypeName(String expected, String actual) {
    if (!expected.equals(actual)) {
      throw new IllegalArgumentException(
          "field \""
              + field.getFullName()
              + "\" must be of type "
              + expected
              + ", but got "
              + actual);
    }
  }

  private static void requireType(FieldDescriptor field, Class<?> expected, Object item) {
    if (!expected.isInstance(item)) {
      throw new IllegalArgumentException(
          "field \""
              + field.getFullName()
              + "\" must be of type "
              + expected.getSimpleName()
              + ", but got "
              + item.getClass().getName());
    }
  }

  private static Class<?> scalarType(FieldDescriptor field) {
    switch (field.getJavaType()) {
      case INT:
      case ENUM:
        return Integer.class;
      case LONG:
        return Long.class;
      case FLOAT:
        return Float.class;
      case DOUBLE:
        return Double.class;
      case BOOLEAN:
        return Boolean.class;
      case STRING:
        return String.class;
      case BYTE_STRING:
        return ByteString.class;
      case MESSAGE:
        return ValidateMessage.class;
    }
    throw new IllegalStateException(
        "field \"" + field.getFullName() + "\" has unknown java type " + field.getJavaType());
  }

  @Override
  public FieldDescriptor fieldDescriptor() {
    return field;
  }

  @Override
  public @Nullable ValidateMessage messageValue() {
    return isMessage() ? message() : null;
  }

  @Override
  public Object rawValue() {
    if (isList()) {
      return field.getJavaType() == JavaType.ENUM ? enumNumbers() : list();
    }
    if (isMap()) {
      return map();
    }
    if (isMessage()) {
      return message();
    }
    return scalar();
  }

  @Override
  public List<Value> repeatedValue() {
    if (!isList()) {
      return Collections.emptyList();
    }
    List<Value> out = new ArrayList<>();
    for (Object item : list()) {
      out.add(new PlainValue(field, item, true));
    }
    return Collections.unmodifiableList(out);
  }

  @Override
  public Map<Value, Value> mapValue() {
    if (!isMap()) {
      return Collections.emptyMap();
    }
    FieldDescriptor keyField = field.getMessageType().findFieldByNumber(1);
    FieldDescriptor valueField = field.getMessageType().findFieldByNumber(2);
    // Keeps the caller's order, so violations come out in the same order on every run.
    Map<Value, Value> out = new LinkedHashMap<>();
    for (Map.Entry<?, ?> entry : map().entrySet()) {
      out.put(
          new PlainValue(keyField, entry.getKey(), false),
          new PlainValue(valueField, entry.getValue(), false));
    }
    return Collections.unmodifiableMap(out);
  }

  @Override
  public Object celValue() {
    if (isList()) {
      List<Object> out = new ArrayList<>();
      for (Value item : repeatedValue()) {
        out.add(item.celValue());
      }
      return out;
    }
    if (isMap()) {
      Map<Object, Object> out = new HashMap<>();
      for (Map.Entry<Value, Value> entry : mapValue().entrySet()) {
        out.put(entry.getKey().celValue(), entry.getValue().celValue());
      }
      return out;
    }
    if (isMessage()) {
      return ValidateMessages.cel(message());
    }
    return scalarCel();
  }

  @Override
  public <T> T value(Class<T> clazz) {
    // ObjectValue reports protobuf-java Timestamp and Duration values as java.time values,
    // including inside a whole list, but ListElementValue reports a single element as a message.
    if (isList()) {
      List<Object> out = new ArrayList<>();
      for (Value item : repeatedValue()) {
        ValidateMessage itemMessage = item.messageValue();
        out.add(itemMessage != null ? timeOrMessage(itemMessage) : item.value(Object.class));
      }
      return clazz.cast(out);
    }
    if (isMap()) {
      Map<Object, Object> out = new HashMap<>();
      for (Map.Entry<Value, Value> entry : mapValue().entrySet()) {
        out.put(entry.getKey().value(Object.class), entry.getValue().value(Object.class));
      }
      return clazz.cast(out);
    }
    if (isMessage()) {
      return clazz.cast(element ? message() : timeOrMessage(message()));
    }
    return clazz.cast(scalarCel());
  }

  private static Object timeOrMessage(ValidateMessage message) {
    Object time = ValidateMessages.time(message);
    return time != null ? time : message;
  }

  private boolean isList() {
    return field.isRepeated() && !field.isMapField() && !element;
  }

  private boolean isMap() {
    return field.isMapField() && !element;
  }

  private boolean isMessage() {
    return !isList() && !isMap() && field.getJavaType() == JavaType.MESSAGE;
  }

  private List<?> list() {
    return value == null ? Collections.emptyList() : (List<?>) value;
  }

  // Enum elements may be Integers or EnumValueDescriptors, so rules such as repeated.unique
  // compare them by number.
  private List<Object> enumNumbers() {
    List<Object> out = new ArrayList<>();
    for (Value item : repeatedValue()) {
      out.add(item.rawValue());
    }
    return out;
  }

  private Map<?, ?> map() {
    return value == null ? Collections.emptyMap() : (Map<?, ?>) value;
  }

  private ValidateMessage message() {
    if (value == null) {
      return new EmptyValidateMessage(field.getMessageType());
    }
    return (ValidateMessage) value;
  }

  private Object scalar() {
    if (field.getJavaType() == JavaType.ENUM) {
      Object number = value == null ? field.getDefaultValue() : value;
      return number instanceof EnumValueDescriptor
          ? ((EnumValueDescriptor) number).getNumber()
          : number;
    }
    return value != null ? value : field.getDefaultValue();
  }

  private Object scalarCel() {
    Object raw = scalar();
    if (field.getJavaType() == JavaType.ENUM) {
      return ((Integer) raw).longValue();
    }
    return ProtoAdapter.scalarToCel(field.getType(), raw);
  }
}
