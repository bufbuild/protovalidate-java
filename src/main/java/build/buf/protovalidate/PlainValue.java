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
import com.google.protobuf.Descriptors.EnumValueDescriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.Descriptors.FieldDescriptor.JavaType;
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
    this.value = value;
    this.element = element;
    checkType();
  }

  // Fails here, naming the field, instead of as a ClassCastException in a rule evaluator.
  private void checkType() {
    if (value == null) {
      return;
    }
    Class<?> expected = expectedType();
    if (expected.isInstance(value)
        || (field.getJavaType() == JavaType.ENUM && value instanceof EnumValueDescriptor)) {
      return;
    }
    throw new IllegalArgumentException(
        "field \""
            + field.getFullName()
            + "\" must be of type "
            + expected.getSimpleName()
            + ", but got "
            + value.getClass().getName());
  }

  private Class<?> expectedType() {
    if (isList()) {
      return List.class;
    }
    if (isMap()) {
      return Map.class;
    }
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
  public <T> T jvmValue(Class<T> clazz) {
    if (isList()) {
      List<Object> out = new ArrayList<>();
      for (Value item : repeatedValue()) {
        out.add(item.jvmValue(Object.class));
      }
      return clazz.cast(out);
    }
    if (isMap()) {
      Map<Object, Object> out = new HashMap<>();
      for (Map.Entry<Value, Value> entry : mapValue().entrySet()) {
        out.put(entry.getKey().jvmValue(Object.class), entry.getValue().jvmValue(Object.class));
      }
      return clazz.cast(out);
    }
    if (isMessage()) {
      // ObjectValue reports singular protobuf-java Timestamp and Duration fields as java.time
      // values, and ListElementValue reports list elements as messages.
      String type = field.getMessageType().getFullName();
      if (!element
          && (type.equals("google.protobuf.Timestamp")
              || type.equals("google.protobuf.Duration"))) {
        return clazz.cast(ValidateMessages.cel(message()));
      }
      return clazz.cast(message());
    }
    return clazz.cast(scalarCel());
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
