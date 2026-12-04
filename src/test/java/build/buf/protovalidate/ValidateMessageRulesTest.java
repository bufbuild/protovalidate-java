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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import build.buf.protovalidate.exceptions.ValidationException;
import build.buf.validate.FieldRules;
import build.buf.validate.Int32Rules;
import build.buf.validate.MapRules;
import build.buf.validate.RepeatedRules;
import build.buf.validate.StringRules;
import build.buf.validate.ValidateProto;
import com.google.protobuf.DescriptorProtos.DescriptorProto;
import com.google.protobuf.DescriptorProtos.EnumDescriptorProto;
import com.google.protobuf.DescriptorProtos.EnumValueDescriptorProto;
import com.google.protobuf.DescriptorProtos.FieldDescriptorProto;
import com.google.protobuf.DescriptorProtos.FieldOptions;
import com.google.protobuf.DescriptorProtos.FileDescriptorProto;
import com.google.protobuf.DescriptorProtos.MessageOptions;
import com.google.protobuf.Descriptors.Descriptor;
import com.google.protobuf.Descriptors.FieldDescriptor;
import com.google.protobuf.Descriptors.FileDescriptor;
import com.google.protobuf.DynamicMessage;
import com.google.protobuf.Message;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Native and standard rules over {@link ValidateMessage} values. */
public class ValidateMessageRulesTest {
  private static final Descriptor RULES = buildRulesDescriptor();
  private static final FieldDescriptor NUMBER = RULES.findFieldByName("number");
  private static final FieldDescriptor LABELS = RULES.findFieldByName("labels");
  private static final FieldDescriptor KINDS = RULES.findFieldByName("kinds");
  private static final FieldDescriptor CHILD = RULES.findFieldByName("child");

  // A native rule can read the wrong type before any CEL rule does, so CEL can't wrap the error.
  @ParameterizedTest(name = "nativeRules={0}")
  @ValueSource(booleans = {true, false})
  public void wrongValueTypeThrowsValidationException(boolean nativeRules) {
    ValidateMessage message = new MapValidateMessage(RULES, Collections.singletonMap(NUMBER, 1L));

    assertThatThrownBy(() -> validator(nativeRules).validate(message))
        .isInstanceOf(ValidationException.class)
        .hasMessageContaining("field \"test.v1.Rules.number\" must be of type Integer");
  }

  // Violations follow the map's order, so they come out the same on every run.
  @ParameterizedTest(name = "nativeRules={0}")
  @ValueSource(booleans = {true, false})
  public void mapViolationsFollowMapOrder(boolean nativeRules) throws Exception {
    List<String> keys = new ArrayList<>();
    DynamicMessage.Builder builder = DynamicMessage.newBuilder(RULES);
    Descriptor entryType = LABELS.getMessageType();
    for (int i = 0; i < 20; i++) {
      String key = String.format("k%02d", i);
      keys.add(key);
      builder.addRepeatedField(
          LABELS,
          DynamicMessage.newBuilder(entryType)
              .setField(entryType.findFieldByName("key"), key)
              .setField(entryType.findFieldByName("value"), "x")
              .build());
    }
    Message message = builder.build();
    Validator validator = validator(nativeRules);

    assertThat(violatedKeys(validator.validate(message))).isEqualTo(keys);
    assertThat(violatedKeys(validator.validate(MapValidateMessage.copyOf(message))))
        .isEqualTo(keys);
  }

  // A list may hold an enum number as an Integer or an EnumValueDescriptor.
  @ParameterizedTest(name = "nativeRules={0}")
  @ValueSource(booleans = {true, false})
  public void uniqueComparesEnumsByNumber(boolean nativeRules) throws Exception {
    Object one = 1;
    Object oneDescriptor = KINDS.getEnumType().findValueByNumber(1);
    ValidateMessage message =
        new MapValidateMessage(
            RULES, Collections.singletonMap(KINDS, Arrays.asList(one, oneDescriptor)));

    ValidationResult result = validator(nativeRules).validate(message);

    assertThat(result.getViolations())
        .extracting(violation -> violation.toProto().getRuleId())
        .containsExactly("repeated.unique");
  }

  // repeated.unique reads the whole list, so elements are checked without wrapping each one.
  @ParameterizedTest(name = "nativeRules={0}")
  @ValueSource(booleans = {true, false})
  public void listLevelRulesCheckElementTypes(boolean nativeRules) {
    ValidateMessage wrongType =
        new MapValidateMessage(RULES, Collections.singletonMap(KINDS, Arrays.asList("a", "b")));
    ValidateMessage nullElement =
        new MapValidateMessage(RULES, Collections.singletonMap(KINDS, Arrays.asList(1, null)));

    assertThatThrownBy(() -> validator(nativeRules).validate(wrongType))
        .isInstanceOf(ValidationException.class)
        .hasMessageContaining("field \"test.v1.Rules.kinds\" must be of type Integer");
    assertThatThrownBy(() -> validator(nativeRules).validate(nullElement))
        .isInstanceOf(ValidationException.class)
        .hasMessageContaining("field \"test.v1.Rules.kinds\" must not contain null values");
  }

  // Rules for the declared type would read another type's fields as unset and skip them.
  @ParameterizedTest(name = "nativeRules={0}")
  @ValueSource(booleans = {true, false})
  public void nestedMessagesAndEnumsMustHaveTheDeclaredType(boolean nativeRules) {
    ValidateMessage wrongMessage =
        new MapValidateMessage(
            RULES,
            Collections.singletonMap(
                CHILD,
                new MapValidateMessage(DescriptorProto.getDescriptor(), Collections.emptyMap())));
    ValidateMessage wrongEnum =
        new MapValidateMessage(
            RULES,
            Collections.singletonMap(
                KINDS,
                Collections.singletonList(
                    FieldDescriptorProto.Type.TYPE_INT32.getValueDescriptor())));

    assertThatThrownBy(() -> validator(nativeRules).validate(wrongMessage))
        .isInstanceOf(ValidationException.class)
        .hasMessageContaining(
            "field \"test.v1.Rules.child\" must be of type test.v1.Rules, but got"
                + " google.protobuf.DescriptorProto");
    assertThatThrownBy(() -> validator(nativeRules).validate(wrongEnum))
        .isInstanceOf(ValidationException.class)
        .hasMessageContaining(
            "field \"test.v1.Rules.kinds\" must be of type test.v1.Kind, but got"
                + " google.protobuf.FieldDescriptorProto.Type");
  }

  // A runtime that builds descriptors again for nested messages would have its fields read with
  // the parent schema's descriptors, which it doesn't recognize, so they'd read as unset.
  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  public void nestedMessagesMustUseTheFieldsDescriptor(boolean nativeRules) {
    Descriptor copy = buildRulesDescriptor();
    ValidateMessage message =
        new MapValidateMessage(
            RULES,
            Collections.singletonMap(
                CHILD,
                new MapValidateMessage(
                    copy, Collections.singletonMap(copy.findFieldByName("number"), -1))));

    assertThatThrownBy(() -> validator(nativeRules).validate(message))
        .isInstanceOf(ValidationException.class)
        .hasMessageContaining(
            "field \"test.v1.Rules.child\" holds a test.v1.Rules whose descriptor isn't the"
                + " field's message type");
  }

  private static List<String> violatedKeys(ValidationResult result) {
    return result.getViolations().stream()
        .map(violation -> violation.toProto().getField().getElements(0).getStringKey())
        .collect(Collectors.toList());
  }

  private static Validator validator(boolean nativeRules) {
    return ValidatorFactory.newBuilder()
        .withConfig(Config.newBuilder().setEnableNativeRules(nativeRules).build())
        .build();
  }

  private static Descriptor buildRulesDescriptor() {
    EnumDescriptorProto kind =
        EnumDescriptorProto.newBuilder()
            .setName("Kind")
            .addValue(
                EnumValueDescriptorProto.newBuilder().setName("KIND_UNSPECIFIED").setNumber(0))
            .addValue(EnumValueDescriptorProto.newBuilder().setName("KIND_ONE").setNumber(1))
            .build();
    DescriptorProto entry =
        DescriptorProto.newBuilder()
            .setName("LabelsEntry")
            .setOptions(MessageOptions.newBuilder().setMapEntry(true))
            .addField(field("key", 1, FieldDescriptorProto.Type.TYPE_STRING))
            .addField(field("value", 2, FieldDescriptorProto.Type.TYPE_STRING))
            .build();
    DescriptorProto rules =
        DescriptorProto.newBuilder()
            .setName("Rules")
            .addNestedType(entry)
            .addField(
                field("number", 1, FieldDescriptorProto.Type.TYPE_INT32)
                    .setOptions(
                        rules(FieldRules.newBuilder().setInt32(Int32Rules.newBuilder().setGte(0)))))
            .addField(
                field("labels", 2, FieldDescriptorProto.Type.TYPE_MESSAGE)
                    .setLabel(FieldDescriptorProto.Label.LABEL_REPEATED)
                    .setTypeName(".test.v1.Rules.LabelsEntry")
                    .setOptions(
                        rules(
                            FieldRules.newBuilder()
                                .setMap(
                                    MapRules.newBuilder()
                                        .setValues(
                                            FieldRules.newBuilder()
                                                .setString(
                                                    StringRules.newBuilder().setMinLen(5)))))))
            .addField(
                field("kinds", 3, FieldDescriptorProto.Type.TYPE_ENUM)
                    .setLabel(FieldDescriptorProto.Label.LABEL_REPEATED)
                    .setTypeName(".test.v1.Kind")
                    .setOptions(
                        rules(
                            FieldRules.newBuilder()
                                .setRepeated(RepeatedRules.newBuilder().setUnique(true)))))
            .addField(
                field("child", 4, FieldDescriptorProto.Type.TYPE_MESSAGE)
                    .setTypeName(".test.v1.Rules"))
            .build();
    try {
      return FileDescriptor.buildFrom(
              FileDescriptorProto.newBuilder()
                  .setName("rules.proto")
                  .setPackage("test.v1")
                  .setSyntax("proto3")
                  .addDependency(ValidateProto.getDescriptor().getName())
                  .addEnumType(kind)
                  .addMessageType(rules)
                  .build(),
              new FileDescriptor[] {ValidateProto.getDescriptor()})
          .findMessageTypeByName("Rules");
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private static FieldDescriptorProto.Builder field(
      String name, int number, FieldDescriptorProto.Type type) {
    return FieldDescriptorProto.newBuilder().setName(name).setNumber(number).setType(type);
  }

  private static FieldOptions rules(FieldRules.Builder rules) {
    return FieldOptions.newBuilder().setExtension(ValidateProto.field, rules.build()).build();
  }
}
