# Immediate Actions - High-Value Files

Based on AST analysis, here are the concrete next steps.

## Summary

- **Files Present:** 12/21 (57.1%)
- **Function parity:** 107/237 matched (target 305) — 45.1%
- **Class/type parity:** 22/39 matched (target 52) — 56.4%
- **Combined symbol parity:** 129/276 matched (target 357) — 46.7%
- **Average inline-code cosine:** 0.29 (function body across 12 matched files)
- **Average documentation cosine:** 0.55 (doc text across 12 matched files)
- **Cheat-zeroed Files:** 0
- **Critical Issues:** 11 files with <0.60 function similarity
- **Needs Review:** 0 files with 0.60-0.84 function similarity
- **Excellent:** 1 files with >=0.85 function similarity

## Priority 1: Fix Incomplete High-Dependency Files

No incomplete high-dependency files detected.

## Priority 2: Port Missing High-Value Files

Critical missing files (>10 dependencies):

No missing high-value files detected.

## Detailed Work Items

Every matched file is listed below with function and type symbol parity.

### 1. chunked_encoder

- **Target:** `base64.ChunkedEncoder`
- **Similarity:** 0.23
- **Dependents:** 2
- **Priority Score:** 2041807.6
- **Functions:** 9/12 matched (target 21)
- **Missing functions:** `chunked_encode_matches_normal_encode_random`, `chunked_encode_str`, `encode_to_string`
- **Types:** 5/6 matched (target 7)
- **Missing types:** `Error`
- **Tests:** 5/8 matched

### 2. engine.naive

- **Target:** `engine.Naive`
- **Similarity:** 0.19
- **Dependents:** 0
- **Priority Score:** 31408.1
- **Functions:** 8/9 matched (target 11)
- **Missing functions:** `new`
- **Types:** 3/5 matched (target 3)
- **Missing types:** `Config`, `DecodeEstimate`

### 3. write.encoder_string_writer

- **Target:** `write.EncoderStringWriter`
- **Similarity:** 0.18
- **Dependents:** 0
- **Priority Score:** 21408.2
- **Functions:** 9/11 matched (target 10)
- **Missing functions:** `consume`, `flush`
- **Types:** 3/3 matched (target 5)
- **Missing types:** _none_
- **Tests:** 2/2 matched

### 4. display

- **Target:** `base64.Display`
- **Similarity:** 0.09
- **Dependents:** 0
- **Priority Score:** 21009.1
- **Functions:** 5/6 matched (target 16)
- **Missing functions:** `encode_to_string`
- **Types:** 3/4 matched (target 5)
- **Missing types:** `Error`
- **Tests:** 2/3 matched

### 5. decode

- **Target:** `base64.Decode`
- **Similarity:** 0.31
- **Dependents:** 0
- **Priority Score:** 12106.9
- **Functions:** 18/19 matched (target 111)
- **Missing functions:** `do_decode_slice_doesnt_clobber_existing_prefix_or_suffix`
- **Types:** 2/2 matched (target 14)
- **Missing types:** _none_
- **Tests:** 9/10 matched

### 6. encode

- **Target:** `base64.Encode`
- **Similarity:** 0.39
- **Dependents:** 0
- **Priority Score:** 11906.1
- **Functions:** 17/18 matched (target 48)
- **Missing functions:** `assert_encoded_length`
- **Types:** 1/1 matched (target 5)
- **Missing types:** _none_
- **Tests:** 9/10 matched

### 7. alphabet

- **Target:** `alphabet.Alphabet`
- **Similarity:** 0.29
- **Dependents:** 0
- **Priority Score:** 11607.1
- **Functions:** 13/13 matched (target 40)
- **Missing functions:** _none_
- **Types:** 2/3 matched (target 8)
- **Missing types:** `Error`
- **Tests:** 8/8 matched

### 8. write.encoder

- **Target:** `write.EncoderWriter`
- **Similarity:** 0.15
- **Dependents:** 0
- **Priority Score:** 1108.5
- **Functions:** 10/10 matched (target 25)
- **Missing functions:** _none_
- **Types:** 1/1 matched (target 2)
- **Missing types:** _none_

### 9. general_purpose.decode

- **Target:** `generalpurpose.Decode`
- **Similarity:** 0.16
- **Dependents:** 0
- **Priority Score:** 1108.4
- **Functions:** 10/10 matched (target 13)
- **Missing functions:** _none_
- **Types:** 1/1 matched (target 2)
- **Missing types:** _none_
- **Tests:** 4/4 matched

### 10. read.decoder

- **Target:** `read.DecoderReader`
- **Similarity:** 0.15
- **Dependents:** 0
- **Priority Score:** 808.5
- **Functions:** 7/7 matched (target 9)
- **Missing functions:** _none_
- **Types:** 1/1 matched
- **Missing types:** _none_

### 11. general_purpose.decode_suffix

- **Target:** `generalpurpose.DecodeSuffix`
- **Similarity:** 0.32
- **Dependents:** 0
- **Priority Score:** 106.8
- **Functions:** 1/1 matched
- **Missing functions:** _none_
- **Types:** 0/0 matched
- **Missing types:** _none_

### 12. prelude

- **Target:** `prelude.Prelude`
- **Similarity:** 1.00
- **Dependents:** 0
- **Priority Score:** 0.0
- **Functions:** 0/0 matched
- **Missing functions:** _none_
- **Types:** 0/0 matched
- **Missing types:** _none_

## Success Criteria

For each file to be considered "complete":
- **Similarity ≥ 0.85** (Excellent threshold)
- All public APIs ported
- All tests ported
- Documentation ported
- port-lint header present

## Reexport / Wiring Modules

These files match `reexport_modules` patterns in `.ast_distance_config.json`. They are filtered out of
normal priority and missing-file ladders because they are wiring
modules, not direct logic ports. Consult them for call-site routing;
do not treat them as the next implementation target by default.

### Missing

| Source | Expected target | Deps | Source path | Expected path |
|--------|-----------------|------|-------------|---------------|
| `general_purpose.mod` | `engine.generalpurpose.Mod` | 0 | `engine/general_purpose/mod.rs` | `engine/generalpurpose/Mod.kt` |
| `engine.mod` | `engine.Mod` | 0 | `engine/mod.rs` | `engine/Mod.kt` |
| `lib` | `Lib` | 0 | `lib.rs` | `Lib.kt` |
| `read.mod` | `read.Mod` | 0 | `read/mod.rs` | `read/Mod.kt` |
| `write.mod` | `write.Mod` | 0 | `write/mod.rs` | `write/Mod.kt` |

