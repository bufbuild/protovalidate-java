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

package build.buf.protovalidate.conformance;

import build.buf.protovalidate.ValidateMessage;
import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.EnumValueDescriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.Message;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * PlainValidateMessage presents a protobuf-java message as another runtime would, through
 * ValidateMessage's plain values, so conformance can run the validator's path for other runtimes.
 */
final class PlainValidateMessage implements ValidateMessage {
  private final Message message;

  PlainValidateMessage(Message message) {
    this.message = message;
  }

  @Override
  public Descriptor getDescriptorForType() {
    return message.getDescriptorForType();
  }

  @Override
  public boolean hasField(FieldDescriptor field) {
    return field.isRepeated() ? message.getRepeatedFieldCount(field) > 0 : message.hasField(field);
  }

  @Override
  public boolean isEmpty() {
    return message.getAllFields().isEmpty() && message.getUnknownFields().asMap().isEmpty();
  }

  @Override
  public @Nullable Object getField(FieldDescriptor field) {
    if (!field.isRepeated() && field.hasPresence() && !message.hasField(field)) {
      return null;
    }
    Object value = message.getField(field);
    if (field.isMapField()) {
      FieldDescriptor keyField = field.getMessageType().findFieldByNumber(1);
      FieldDescriptor valueField = field.getMessageType().findFieldByNumber(2);
      Map<Object, Object> out = new LinkedHashMap<>();
      for (Object entry : (List<?>) value) {
        Message entryMessage = (Message) entry;
        out.put(plain(entryMessage.getField(keyField)), plain(entryMessage.getField(valueField)));
      }
      return out;
    }
    if (field.isRepeated()) {
      List<Object> out = new ArrayList<>();
      for (Object element : (List<?>) value) {
        out.add(plain(element));
      }
      return out;
    }
    return plain(value);
  }

  private static Object plain(Object value) {
    if (value instanceof EnumValueDescriptor) {
      return ((EnumValueDescriptor) value).getNumber();
    }
    if (value instanceof Message) {
      return new PlainValidateMessage((Message) value);
    }
    return value;
  }
}
