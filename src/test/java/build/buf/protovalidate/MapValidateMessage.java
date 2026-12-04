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

import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.EnumValueDescriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.Message;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

final class MapValidateMessage implements ValidateMessage {
  private final Descriptor descriptor;
  private final Map<FieldDescriptor, Object> fields;

  MapValidateMessage(Descriptor descriptor, Map<FieldDescriptor, Object> fields) {
    this.descriptor = descriptor;
    this.fields = fields;
  }

  // Lets a test validate the same contents as a protobuf-java message and as plain values.
  static MapValidateMessage copyOf(Message message) {
    Map<FieldDescriptor, Object> fields = new HashMap<>();
    for (Map.Entry<FieldDescriptor, Object> entry : message.getAllFields().entrySet()) {
      fields.put(entry.getKey(), plain(entry.getKey(), entry.getValue()));
    }
    return new MapValidateMessage(message.getDescriptorForType(), fields);
  }

  private static Object plain(FieldDescriptor field, Object value) {
    if (field.isMapField()) {
      FieldDescriptor keyField = field.getMessageType().findFieldByNumber(1);
      FieldDescriptor valueField = field.getMessageType().findFieldByNumber(2);
      Map<Object, Object> map = new LinkedHashMap<>();
      for (Object entry : (List<?>) value) {
        Message entryMessage = (Message) entry;
        map.put(
            element(entryMessage.getField(keyField)), element(entryMessage.getField(valueField)));
      }
      return map;
    }
    if (field.isRepeated()) {
      List<Object> list = new ArrayList<>();
      for (Object element : (List<?>) value) {
        list.add(element(element));
      }
      return list;
    }
    return element(value);
  }

  private static Object element(Object value) {
    if (value instanceof Message) {
      return copyOf((Message) value);
    }
    if (value instanceof EnumValueDescriptor) {
      return ((EnumValueDescriptor) value).getNumber();
    }
    return value;
  }

  @Override
  public Descriptor getDescriptorForType() {
    return descriptor;
  }

  @Override
  public boolean hasField(FieldDescriptor field) {
    Object value = fields.get(field);
    if (value instanceof Map) {
      return !((Map<?, ?>) value).isEmpty();
    }
    if (value instanceof List) {
      return !((List<?>) value).isEmpty();
    }
    if (value == null || value instanceof ValidateMessage || field.hasPresence()) {
      return value != null;
    }
    return !value.equals(field.getDefaultValue());
  }

  @Override
  public @Nullable Object getField(FieldDescriptor field) {
    return fields.get(field);
  }
}
