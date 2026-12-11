# Immediate Actions - High-Value Files

Based on AST analysis, here are the concrete next steps.

## Summary

- **Files Present:** 10/21 (47.6%)
- **Function parity:** 61/237 matched (target 82) — 25.7%
- **Class/type parity:** 17/39 matched (target 29) — 43.6%
- **Combined symbol parity:** 78/276 matched (target 111) — 28.3%
- **Average inline-code cosine:** 0.16 (function body across 10 matched files)
- **Average documentation cosine:** 0.90 (doc text across 10 matched files)
- **Cheat-zeroed Files:** 1
- **Critical Issues:** 10 files with <0.60 function similarity
- **Needs Review:** 0 files with 0.60-0.84 function similarity
- **Excellent:** 0 files with >=0.85 function similarity

## Priority 1: Fix Incomplete High-Dependency Files

No incomplete high-dependency files detected.

## Priority 2: Port Missing High-Value Files

Critical missing files (>10 dependencies):

No missing high-value files detected.

## Detailed Work Items

Every matched file is listed below with function and type symbol parity.

### 1. chunked_encoder

- **Target:** `chunkedencoder.ChunkedEncoder`
- **Similarity:** 0.10
- **Dependents:** 2
- **Priority Score:** 2101809.0
- **Functions:** 4/12 matched (target 4)
- **Missing functions:** `chunked_encode_empty`, `chunked_encode_intermediate_fast_loop`, `chunked_encode_fast_loop`, `chunked_encode_slow_loop_only`, `chunked_encode_matches_normal_encode_random_string_sink`, `chunked_encode_matches_normal_encode_random`, `chunked_encode_str`, `encode_to_string`
- **Types:** 4/6 matched (target 4)
- **Missing types:** `SinkTestHelper`, `StringSinkTestHelper`
- **Tests:** 0/8 matched

### 2. decode

- **Target:** `decode.Decode`
- **Similarity:** 0.20
- **Dependents:** 0
- **Priority Score:** 102108.0
- **Functions:** 9/19 matched (target 11)
- **Missing functions:** `decode_into_nonempty_vec_doesnt_clobber_existing_prefix`, `decode_slice_doesnt_clobber_existing_prefix_or_suffix`, `decode_slice_unchecked_doesnt_clobber_existing_prefix_or_suffix`, `decode_engine_estimation_works_for_various_lengths`, `decode_slice_output_length_errors`, `do_decode_slice_doesnt_clobber_existing_prefix_or_suffix`, `decode_error`, `decode_slice_error`, `deprecated_fns`, `decoded_len_est`
- **Types:** 2/2 matched (target 8)
- **Missing types:** _none_
- **Tests:** 0/10 matched

### 3. encode

- **Target:** `encode.Encode`
- **Similarity:** 0.23
- **Dependents:** 0
- **Priority Score:** 101907.7
- **Functions:** 8/18 matched
- **Missing functions:** `encoded_size_correct_standard`, `encoded_size_correct_no_pad`, `encoded_size_overflow`, `encode_engine_string_into_nonempty_buffer_doesnt_clobber_prefix`, `encode_engine_slice_into_nonempty_buffer_doesnt_clobber_suffix`, `encode_to_slice_random_valid_utf8`, `encode_with_padding_random_valid_utf8`, `add_padding_random_valid_utf8`, `assert_encoded_length`, `encode_imap`
- **Types:** 1/1 matched (target 3)
- **Missing types:** _none_
- **Tests:** 0/10 matched

### 4. alphabet

- **Target:** `alphabet.Alphabet`
- **Similarity:** 0.13
- **Dependents:** 0
- **Priority Score:** 91608.7
- **Functions:** 5/13 matched (target 7)
- **Missing functions:** `detects_duplicate_start`, `detects_duplicate_end`, `detects_duplicate_middle`, `detects_length`, `detects_padding`, `detects_unprintable`, `same_as_unchecked`, `str_same_as_input`
- **Types:** 2/3 matched (target 6)
- **Missing types:** `Error`
- **Tests:** 0/8 matched

### 5. display

- **Target:** `display.Display`
- **Similarity:** 0.15
- **Dependents:** 0
- **Priority Score:** 51008.5
- **Functions:** 3/6 matched (target 4)
- **Missing functions:** `basic_display`, `display_encode_matches_normal_encode`, `encode_to_string`
- **Types:** 2/4 matched (target 2)
- **Missing types:** `Error`, `DisplaySinkTestHelper`
- **Tests:** 0/3 matched

### 6. general_purpose.decode

- **Target:** `engine.generalpurpose.decode.Decode`
- **Similarity:** 0.19
- **Dependents:** 0
- **Priority Score:** 41108.1
- **Functions:** 6/10 matched (target 6)
- **Missing functions:** `decode_chunk_8_writes_only_6_bytes`, `decode_chunk_4_writes_only_3_bytes`, `estimate_short_lengths`, `estimate_via_u128_inflation`
- **Types:** 1/1 matched
- **Missing types:** _none_
- **Tests:** 0/4 matched

### 7. write.encoder_string_writer

- **Target:** `encoderstringwriter.EncoderStringWriter`
- **Similarity:** 0.21
- **Dependents:** 0
- **Priority Score:** 31407.9
- **Functions:** 8/11 matched
- **Missing functions:** `consume`, `every_possible_split_of_input`, `incremental_writes`
- **Types:** 3/3 matched
- **Missing types:** _none_
- **Tests:** 0/2 matched

### 8. write.encoder

- **Target:** `encoder.Encoder`
- **Similarity:** 0.17
- **Dependents:** 0
- **Priority Score:** 1108.3
- **Functions:** 10/10 matched (target 11)
- **Missing functions:** _none_
- **Types:** 1/1 matched
- **Missing types:** _none_

### 9. read.decoder

- **Target:** `decoder.Decoder`
- **Similarity:** 0.23
- **Dependents:** 0
- **Priority Score:** 807.7
- **Functions:** 7/7 matched (target 9)
- **Missing functions:** _none_
- **Types:** 1/1 matched
- **Missing types:** _none_

### 10. general_purpose.decode_suffix

- **Target:** `decodesuffix.DecodeSuffix [ZERO]`
- **Similarity:** 0.00
- **Dependents:** 0
- **Priority Score:** 110.0
- **Functions:** 1/1 matched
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

