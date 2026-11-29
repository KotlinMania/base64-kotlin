import Testing
import Base64
import KotlinStdlib

@Suite("Base64 Swift Export Tests")
struct Base64ExportTests {
    // Mirrors the public sizing cases in EncodeTest.kt without allocating large buffers.
    @Test
    func testPaddedEncodedLengths() {
        let cases: [(input: Int32, expected: Int32)] = [
            (0, 0), (1, 4), (2, 4), (3, 4), (4, 8), (5, 8), (6, 8),
            (7, 12), (8, 12), (9, 12), (54, 72), (55, 76), (56, 76),
            (57, 76), (58, 80),
        ]
        for item in cases {
            #expect((Base64.encodedLen(bytesLen: item.input, padding: true)) == (item.expected), "Padded length for \(item.input) bytes")
        }
    }

    @Test
    func testUnpaddedEncodedLengths() {
        let cases: [(input: Int32, expected: Int32)] = [
            (0, 0), (1, 2), (2, 3), (3, 4), (4, 6), (5, 7), (6, 8),
            (7, 10), (8, 11), (9, 12), (54, 72), (55, 74), (56, 75),
            (57, 76), (58, 78),
        ]
        for item in cases {
            #expect((Base64.encodedLen(bytesLen: item.input, padding: false)) == (item.expected), "Unpadded length for \(item.input) bytes")
        }
    }

    @Test
    func testEncodedLengthOverflowReturnsNil() {
        // The final complete three-byte group fits. A padded remainder does not.
        #expect((Base64.encodedLen(bytesLen: 1_610_612_733, padding: true)) == (2_147_483_644))
        #expect((Base64.encodedLen(bytesLen: 1_610_612_734, padding: true)) == nil)
        #expect((Base64.encodedLen(bytesLen: 1_610_612_734, padding: false)) == (2_147_483_646))
        #expect((Base64.encodedLen(bytesLen: 1_610_612_735, padding: false)) == (Int32.max))
        #expect((Base64.encodedLen(bytesLen: 1_610_612_736, padding: false)) == nil)
        #expect((Base64.encodedLen(bytesLen: Int32.max, padding: true)) == nil)
        #expect((Base64.encodedLen(bytesLen: Int32.max, padding: false)) == nil)
    }

    @Test
    func testDecodedLengthEstimatesRoundUpToWholeGroups() {
        // Decode.kt delegates to GeneralPurposeEstimate's four-symbol groups.
        let cases: [(input: Int32, expected: Int32)] = [
            (0, 0), (1, 3), (2, 3), (3, 3), (4, 3), (5, 6), (7, 6),
            (8, 6), (9, 9), (76, 57), (77, 60), (Int32.max, 1_610_612_736),
        ]
        for item in cases {
            #expect((Base64.decodedLenEstimate(encodedLen: item.input)) == (item.expected))
        }
    }

    @Test
    func testStandardAndUrlSafeAlphabetSymbolsRemainDistinct() {
        let standard = alphabet.Alphabet.Companion.shared.STANDARD
        let urlSafe = alphabet.Alphabet.Companion.shared.URL_SAFE
        #expect((standard.asString()) == ("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"))
        #expect((urlSafe.asStr()) == ("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"))
        #expect((standard.asStr()) == (standard.asString()))
        #expect((urlSafe.asString()) == (urlSafe.asStr()))
        #expect(standard.equals(other: alphabet.STANDARD))
        #expect(!(standard.equals(other: urlSafe)))
    }

    @Test
    func testConfigurationCopiesPreserveOtherPoliciesAndOriginal() {
        let original = engine.generalpurpose.GeneralPurposeConfig(
            shouldEncodePadding: true,
            decodeAllowTrailingBits: false,
            decodePaddingMode: .RequireCanonical
        )
        let unpadded = original.withEncodePadding(padding: false)
        let permissive = unpadded.withDecodeAllowTrailingBits(allow: true)
        let indifferent = permissive.withDecodePaddingMode(mode: .Indifferent)

        #expect(original.encodePadding())
        #expect(!(unpadded.encodePadding()))
        #expect(!(permissive.encodePadding()))
        #expect(!(indifferent.encodePadding()))
        #expect(original.equals(other: engine.generalpurpose.GeneralPurposeConfig.Companion.shared.new()))
        #expect(unpadded.equals(other: engine.generalpurpose.GeneralPurposeConfig(
            shouldEncodePadding: false, decodeAllowTrailingBits: false, decodePaddingMode: .RequireCanonical
        )))
        #expect(permissive.equals(other: engine.generalpurpose.GeneralPurposeConfig(
            shouldEncodePadding: false, decodeAllowTrailingBits: true, decodePaddingMode: .RequireCanonical
        )))
        #expect(indifferent.equals(other: engine.generalpurpose.GeneralPurposeConfig(
            shouldEncodePadding: false, decodeAllowTrailingBits: true, decodePaddingMode: .Indifferent
        )))
        #expect(!(original.equals(other: indifferent)))
    }

    @Test
    func testGeneralPurposeRetainsConfigurationAndProducesEstimates() {
        let configuration = engine.generalpurpose.NO_PAD
        let codec = engine.generalpurpose.GeneralPurpose(
            alphabet: alphabet.URL_SAFE, config: configuration
        )
        #expect(!(codec.config().encodePadding()))
        #expect(codec.config().equals(other: configuration))
        #expect(codec.config().equals(other: engine.generalpurpose.GeneralPurposeConfig(
            shouldEncodePadding: false, decodeAllowTrailingBits: false, decodePaddingMode: .RequireNone
        )))
        #expect((codec.internalDecodedLenEstimate(inputLen: 0).decodedLenEstimate()) == (0))
        #expect((codec.internalDecodedLenEstimate(inputLen: 4).decodedLenEstimate()) == (3))
        #expect((codec.internalDecodedLenEstimate(inputLen: 5).decodedLenEstimate()) == (6))
    }

    @Test
    func testEmptyWriterOutputEncodesAsEmptyString() {
        // The empty writer supplies a byte array without prepopulated content.
        let writer = io.MutableByteArrayWriter()
        let input = writer.toByteArray()
        #expect((input.size) == (0))
        #expect((Base64.encode(input: input)) == (""))
    }

    @Test
    func testNonemptyCodecRoundtrip() throws {
        let original = kotlin.ByteArray(size: 3)
        original._set(index: 0, value: 102)
        original._set(index: 1, value: 111)
        original._set(index: 2, value: 111)
        #expect(Base64.encode(input: original) == "Zm9v")

        let encoded = kotlin.ByteArray(size: 4)
        encoded._set(index: 0, value: 90)
        encoded._set(index: 1, value: 109)
        encoded._set(index: 2, value: 57)
        encoded._set(index: 3, value: 118)
        let decoded = try #require(Base64.decode(input: encoded).getOrNull() as? kotlin.ByteArray)
        #expect(decoded.size == 3)
        #expect(decoded._get(index: 0) == 102)
        #expect(decoded._get(index: 1) == 111)
        #expect(decoded._get(index: 2) == 111)
    }

}
