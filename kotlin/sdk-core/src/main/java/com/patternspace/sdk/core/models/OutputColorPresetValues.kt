package com.patternspace.sdk.core.models

import kotlinx.serialization.Serializable

// Open strings: a host may use values this SDK does not name, and they survive decoding and encoding.
// Names and values are the Swift SDK's.

/** Identifies an output color preset. Hosts may offer presets this SDK does not name. */
@Serializable
@JvmInline
public value class OutputColorPresetId(public val rawValue: String) {
    public companion object {
        public val deviceNative: OutputColorPresetId = OutputColorPresetId("deviceNative")
        public val managedSRGB: OutputColorPresetId = OutputColorPresetId("managedSRGB")
        public val managedDisplayP3: OutputColorPresetId = OutputColorPresetId("managedDisplayP3")
        public val managedRec2020: OutputColorPresetId = OutputColorPresetId("managedRec2020")
        public val hdrP3D65PQ: OutputColorPresetId = OutputColorPresetId("hdrP3D65PQ")
        public val hdrBT2020PQ: OutputColorPresetId = OutputColorPresetId("hdrBT2020PQ")
        public val extLinearSRGBHDR: OutputColorPresetId = OutputColorPresetId("extLinearSRGBHDR")
        public val linearHDRP3D65: OutputColorPresetId = OutputColorPresetId("linearHDRP3D65")
        public val linearHDRBT2020: OutputColorPresetId = OutputColorPresetId("linearHDRBT2020")
        public val sdrReferenceSRGB: OutputColorPresetId = OutputColorPresetId("sdrReferenceSRGB")
        public val sdrReferenceAdobeRGB1998: OutputColorPresetId = OutputColorPresetId("sdrReferenceAdobeRGB1998")
        public val sdrReferenceAppleRGB: OutputColorPresetId = OutputColorPresetId("sdrReferenceAppleRGB")
        public val sdrReferenceProPhotoRGB: OutputColorPresetId = OutputColorPresetId("sdrReferenceProPhotoRGB")
        public val sdrReferenceBT601SMPTEC: OutputColorPresetId = OutputColorPresetId("sdrReferenceBT601SMPTEC")
        public val sdrReferenceBT601EBU: OutputColorPresetId = OutputColorPresetId("sdrReferenceBT601EBU")
        public val sdrReferenceBT709Gamma22: OutputColorPresetId = OutputColorPresetId("sdrReferenceBT709Gamma22")
        public val sdrReferenceBT709Gamma24: OutputColorPresetId = OutputColorPresetId("sdrReferenceBT709Gamma24")
        public val sdrReferenceBT709BT1886: OutputColorPresetId = OutputColorPresetId("sdrReferenceBT709BT1886")
        public val sdrReferenceBT2020Gamma22: OutputColorPresetId = OutputColorPresetId("sdrReferenceBT2020Gamma22")
        public val sdrReferenceBT2020Gamma24: OutputColorPresetId = OutputColorPresetId("sdrReferenceBT2020Gamma24")
        public val sdrReferenceBT2020BT1886: OutputColorPresetId = OutputColorPresetId("sdrReferenceBT2020BT1886")
        public val sdrReferenceP3DCIGamma26: OutputColorPresetId = OutputColorPresetId("sdrReferenceP3DCIGamma26")
        public val sdrReferenceP3D65Gamma22: OutputColorPresetId = OutputColorPresetId("sdrReferenceP3D65Gamma22")
        public val sdrReferenceP3D65Gamma24: OutputColorPresetId = OutputColorPresetId("sdrReferenceP3D65Gamma24")
        public val sdrReferenceP3D65Gamma26: OutputColorPresetId = OutputColorPresetId("sdrReferenceP3D65Gamma26")
    }
}

@Serializable
@JvmInline
public value class OutputColorPresetFamily(public val rawValue: String) {
    public companion object {
        public val device: OutputColorPresetFamily = OutputColorPresetFamily("device")
        public val sdrReference: OutputColorPresetFamily = OutputColorPresetFamily("sdrReference")
        public val hdrReference: OutputColorPresetFamily = OutputColorPresetFamily("hdrReference")
        public val linearHDR: OutputColorPresetFamily = OutputColorPresetFamily("linearHDR")
    }
}

@Serializable
@JvmInline
public value class OutputColorPresetGamut(public val rawValue: String) {
    public companion object {
        public val displayNative: OutputColorPresetGamut = OutputColorPresetGamut("displayNative")
        public val srgb: OutputColorPresetGamut = OutputColorPresetGamut("srgb")
        public val displayP3: OutputColorPresetGamut = OutputColorPresetGamut("displayP3")
        public val p3D65: OutputColorPresetGamut = OutputColorPresetGamut("p3D65")
        public val p3DCI: OutputColorPresetGamut = OutputColorPresetGamut("p3DCI")
        public val bt601SMPTEC: OutputColorPresetGamut = OutputColorPresetGamut("bt601SMPTEC")
        public val bt601EBU: OutputColorPresetGamut = OutputColorPresetGamut("bt601EBU")
        public val bt709: OutputColorPresetGamut = OutputColorPresetGamut("bt709")
        public val bt2020: OutputColorPresetGamut = OutputColorPresetGamut("bt2020")
        public val adobeRGB1998: OutputColorPresetGamut = OutputColorPresetGamut("adobeRGB1998")
        public val appleRGB: OutputColorPresetGamut = OutputColorPresetGamut("appleRGB")
        public val proPhotoRGB: OutputColorPresetGamut = OutputColorPresetGamut("proPhotoRGB")
    }
}

@Serializable
@JvmInline
public value class OutputColorPresetWhitePoint(public val rawValue: String) {
    public companion object {
        public val displayNative: OutputColorPresetWhitePoint = OutputColorPresetWhitePoint("displayNative")
        public val d50: OutputColorPresetWhitePoint = OutputColorPresetWhitePoint("d50")
        public val d60: OutputColorPresetWhitePoint = OutputColorPresetWhitePoint("d60")
        public val d65: OutputColorPresetWhitePoint = OutputColorPresetWhitePoint("d65")
        public val dci: OutputColorPresetWhitePoint = OutputColorPresetWhitePoint("dci")
    }
}

@Serializable
@JvmInline
public value class OutputColorPresetTransfer(public val rawValue: String) {
    public companion object {
        public val displayNative: OutputColorPresetTransfer = OutputColorPresetTransfer("displayNative")
        public val displayCode: OutputColorPresetTransfer = OutputColorPresetTransfer("displayCode")
        public val linear: OutputColorPresetTransfer = OutputColorPresetTransfer("linear")
        public val srgb: OutputColorPresetTransfer = OutputColorPresetTransfer("srgb")
        public val gamma22: OutputColorPresetTransfer = OutputColorPresetTransfer("gamma2.2")
        public val gamma24: OutputColorPresetTransfer = OutputColorPresetTransfer("gamma2.4")
        public val gamma26: OutputColorPresetTransfer = OutputColorPresetTransfer("gamma2.6")
        public val bt1886: OutputColorPresetTransfer = OutputColorPresetTransfer("bt1886")
        public val pqSt2084: OutputColorPresetTransfer = OutputColorPresetTransfer("pqSt2084")
        public val proPhotoROMM: OutputColorPresetTransfer = OutputColorPresetTransfer("proPhotoROMM")
    }
}

@Serializable
@JvmInline
public value class OutputColorPresetInputEncoding(public val rawValue: String) {
    public companion object {
        public val displayCode: OutputColorPresetInputEncoding = OutputColorPresetInputEncoding("displayCode")
        public val linear: OutputColorPresetInputEncoding = OutputColorPresetInputEncoding("linear")
        public val srgb: OutputColorPresetInputEncoding = OutputColorPresetInputEncoding("srgb")
        public val gamma22: OutputColorPresetInputEncoding = OutputColorPresetInputEncoding("gamma2.2")
        public val gamma24: OutputColorPresetInputEncoding = OutputColorPresetInputEncoding("gamma2.4")
        public val gamma26: OutputColorPresetInputEncoding = OutputColorPresetInputEncoding("gamma2.6")
        public val bt1886: OutputColorPresetInputEncoding = OutputColorPresetInputEncoding("bt1886")
        public val pqSt2084: OutputColorPresetInputEncoding = OutputColorPresetInputEncoding("pqSt2084")
        public val proPhotoROMM: OutputColorPresetInputEncoding = OutputColorPresetInputEncoding("proPhotoROMM")
    }
}

@Serializable
@JvmInline
public value class OutputColorPresetDynamicRange(public val rawValue: String) {
    public companion object {
        public val sdr: OutputColorPresetDynamicRange = OutputColorPresetDynamicRange("sdr")
        public val hdr: OutputColorPresetDynamicRange = OutputColorPresetDynamicRange("hdr")
    }
}

@Serializable
@JvmInline
public value class OutputColorPresetToneMapping(public val rawValue: String) {
    public companion object {
        public val none: OutputColorPresetToneMapping = OutputColorPresetToneMapping("none")
        public val rolloff: OutputColorPresetToneMapping = OutputColorPresetToneMapping("rolloff")
    }
}

@Serializable
@JvmInline
public value class OutputColorPresetMeasurementRange(public val rawValue: String) {
    public companion object {
        public val full: OutputColorPresetMeasurementRange = OutputColorPresetMeasurementRange("full")
        public val legal: OutputColorPresetMeasurementRange = OutputColorPresetMeasurementRange("legal")
    }
}

@Serializable
@JvmInline
public value class OutputColorPresetImplementationStatus(public val rawValue: String) {
    public companion object {
        public val native: OutputColorPresetImplementationStatus = OutputColorPresetImplementationStatus("native")
        public val profileFallback: OutputColorPresetImplementationStatus = OutputColorPresetImplementationStatus("profileFallback")
        public val unsupported: OutputColorPresetImplementationStatus = OutputColorPresetImplementationStatus("unsupported")
        public val insufficientHeadroom: OutputColorPresetImplementationStatus = OutputColorPresetImplementationStatus("insufficientHeadroom")
    }
}
