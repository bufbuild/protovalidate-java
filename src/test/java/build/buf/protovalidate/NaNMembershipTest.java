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

import build.buf.protovalidate.exceptions.ValidationException;
import com.example.noimports.validationtest.DoubleNaNIn;
import com.example.noimports.validationtest.DoubleNaNNotIn;
import com.google.protobuf.Message;
import dev.cel.bundle.Cel;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * NaN is never equal to itself, so it is never a member of an {@code in} or {@code not_in} list.
 * cel-java before 0.16.0 found NaN in a list that holds NaN, which broke the CEL path.
 */
class NaNMembershipTest {

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void nanIsNotInListOfNaN(boolean enableNativeRules) throws ValidationException {
    DoubleNaNIn msg = DoubleNaNIn.newBuilder().setVal(Double.NaN).build();
    assertThat(ruleIds(validator(enableNativeRules), msg)).containsExactly("double.in");
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void nanPassesNotInListOfNaN(boolean enableNativeRules) throws ValidationException {
    DoubleNaNNotIn msg = DoubleNaNNotIn.newBuilder().setVal(Double.NaN).build();
    assertThat(ruleIds(validator(enableNativeRules), msg)).isEmpty();
  }

  @Test
  void celInOperatorDoesNotMatchNaN() throws Exception {
    Cel cel = ValidateLibrary.newCel();
    Object result =
        cel.createProgram(cel.compile("double('NaN') in [double('NaN')]").getAst())
            .eval(Collections.emptyMap());
    assertThat(result).isEqualTo(false);
  }

  private static Validator validator(boolean enableNativeRules) {
    return ValidatorFactory.newBuilder()
        .withConfig(Config.newBuilder().setEnableNativeRules(enableNativeRules).build())
        .build();
  }

  private static List<String> ruleIds(Validator validator, Message msg) throws ValidationException {
    return validator.validate(msg).getViolations().stream()
        .map(violation -> violation.toProto().getRuleId())
        .collect(Collectors.toList());
  }
}
