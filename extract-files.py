#!/usr/bin/env -S PYTHONPATH=../../../tools/extract-utils python3
#
# SPDX-FileCopyrightText: The LineageOS Project
# SPDX-License-Identifier: Apache-2.0
#

from extract_utils.fixups_blob import (
    BlobFixupCtx,
    File,
    blob_fixup,
    blob_fixups_user_type,
)
from extract_utils.fixups_lib import (
    lib_fixup_remove,
    lib_fixups,
    lib_fixups_user_type,
)
from extract_utils.main import (
    ExtractUtils,
    ExtractUtilsModule,
)

def apply_binary_patches(
    file_path: str,
    patches: list[tuple[int, bytes, bytes]],
):
    with open(file_path, 'rb+') as f:
        content = bytearray(f.read())
        for o, old, _ in patches:
            if content[o:o + 4] != old:
                raise ValueError(
                    f'Unexpected bytes at {o:#x} in {file_path}: '
                    f'expected {old.hex()}, got {bytes(content[o:o + 4]).hex()}'
                )
        for o, _, new in patches:
            content[o:o + 4] = new
        f.seek(0)
        f.write(content)


def blob_fixup_miface_weak_nonsecure(
    ctx: BlobFixupCtx,
    file: File,
    file_path: str,
    *args,
    **kwargs,
):
    # Use the non-secure camera and report WEAK strength
    patches = [
        (0x4C100, b'\x5a\x65\x41\x39', b'\xfa\x03\x1f\x2a'),  # mov w26, wzr
        (0x4C818, b'\x33\x65\x41\x39', b'\xf3\x03\x1f\x2a'),  # mov w19, wzr
        (0x75EF4, b'\xea\x13\x40\x39', b'\x2a\x00\x80\x52'),  # mov w10, #1
    ]
    apply_binary_patches(file_path, patches)


def blob_fixup_misoundfx_close_deadlock(
    ctx: BlobFixupCtx,
    file: File,
    file_path: str,
    *args,
    **kwargs,
):
    # EffectMiSound::command(STOP) enters DRAINING via startDraining() without
    # setting EffectThread::mStop, and EffectImpl::close() calls notifyEventFlag()
    # before destroyThread(). If the worker wakes before destroyThread() sets
    # mStop/mExit, threadLoop() re-enters EventFlag::wait() and deadlocks
    # pthread_join(). Call stopThread() before notifyEventFlag() in close().
    patches = [
        # Skip LOG(INFO) in RETURN_OK_IF(mState == State::INIT) to reuse 0x76040
        (0x75EDC, b'\x21\xfd\xff\xb0', b'\x05\x00\x00\x14'),  # b 0x75ef0
        (0x75F38, b'\x81\xe6\x40\xb9', b'\x42\x00\x00\x14'),  # b 0x76040
        (0x76040, b'\xa4\x41\x00\x94', b'\x80\x42\x01\x91'),  # add x0, x20, #0x50
        (0x76044, b'\xf5\x03\x00\xaa', b'\x8d\x42\x00\x94'),  # bl EffectThread::stopThread@plt
        (0x76048, b'\x17\x00\x40\xb9', b'\x81\xe6\x40\xb9'),  # ldr w1, [x20, #0xe4]
        (0x7604C, b'\x21\xfd\xff\x90', b'\xe0\x03\x14\xaa'),  # mov x0, x20
        (0x76050, b'\x21\x3c\x3b\x91', b'\x84\x42\x00\x94'),  # bl EffectImpl::notifyEventFlag@plt
        (0x76054, b'\x24\xfd\xff\x90', b'\xbc\xff\xff\x17'),  # b 0x75f44
    ]
    apply_binary_patches(file_path, patches)

namespace_imports = [
    'device/xiaomi/sm8850-common',
    'hardware/qcom-caf/sm8850',
    'hardware/qcom-caf/wlan',
    'hardware/xiaomi',
    'vendor/qcom/opensource/commonsys/display',
    'vendor/qcom/opensource/commonsys-intf/display',
    'vendor/qcom/opensource/dataservices',
]

def lib_fixup_vendor_suffix(lib: str, partition: str, *args, **kwargs):
    return f'{lib}_{partition}' if partition == 'vendor' else None

def lib_fixup_system_suffix(lib: str, partition: str, *args, **kwargs):
    return f'{lib}_system' if partition in ['system', 'system_ext', 'product'] else None

lib_fixups: lib_fixups_user_type = {
    **lib_fixups,
    (
        'vendor.qti.ImsRtpService-V2-ndk',
        'vendor.qti.diaghal-V1-ndk',
        'vendor.qti.qccsyshal_aidl-V1-ndk',
        'vendor.qti.qccvndhal_aidl-V2-ndk',
    ): lib_fixup_vendor_suffix,
    'libaudiofoundation': lib_fixup_system_suffix,
    (
        'libcamxcommonutils',
        'libframemaster',
        'libmialgo',
        'vendor.xiaomi.hardware.aon.auth-V1-ndk',
    ): lib_fixup_remove,
}

blob_fixups: blob_fixups_user_type = {
    'vendor/bin/wfdhdcphalservice': blob_fixup()
        .add_needed('libwfdhdcp_persist.so'),
    'vendor/etc/init/vppservice.rc': blob_fixup()
        .regex_replace(r'(\n[ \t]*)oneshot', r'\1oneshot\1disabled')
        .add_line_if_missing('on property:init.svc.vendor.cdsprpcd=running')
        .add_line_if_missing('    start vendor.vppservice'),
    'system_ext/etc/init/qspa_system.rc': blob_fixup()
        .regex_replace(r'\$\{ro\.boot\.vendor\.qspa:-default\}', 'default'),
    (
        'odm/lib64/hw/displayfeature.default.so',
        'odm/lib64/libmiXmlParser.so',
        'vendor/bin/hw/audiohalservice.qti',
        'vendor/bin/hw/vendor.qti.hardware.display.composer-service',
        'vendor/lib64/hw/libaudioeffecthal.qti.so',
        'vendor/lib64/libaudiocloudctrl.so',
        'vendor/lib64/libdemura_oem_plugin.so',
        'vendor/lib64/libxlog.so',
        'vendor/lib64/soundfx/libquasar.so',
    ): blob_fixup()
        .replace_needed('libtinyxml2.so', 'libtinyxml2-v36.so'),
    'vendor/lib64/libsdmclient.so': blob_fixup()
        .patchelf_version('0_9')
        .replace_needed('libtinyxml2.so', 'libtinyxml2-v36.so'),
     (
       'odm/lib64/hw/displayfeature.default.so',
       'odm/lib64/libadaptivehdr.so',
       'odm/lib64/libcolortempmode.so',
       'odm/lib64/libdither.so',
       'odm/lib64/libhistprocess.so',
       'odm/lib64/libmiBrightness.so',
       'odm/lib64/libmiSensorCtrl.so',
       'odm/lib64/libpaperMode.so',
       'odm/lib64/librhytheyecare.so',
       'odm/lib64/libsdr2hdr.so',
       'odm/lib64/libsre.so',
       'odm/lib64/libtruetone.so',
       'odm/lib64/libvideomode.so',
       'odm/lib64/libdynamicelvss.so',
     ): blob_fixup()
        .replace_needed('android.hardware.sensors-V2-ndk.so','android.hardware.sensors-V3-ndk.so'),
     (
       'vendor/lib64/libdolbyui.so',
     ): blob_fixup()
        .replace_needed('android.hardware.graphics.common-V6-ndk.so','android.hardware.graphics.common-V7-ndk.so'),
    (
        'vendor/lib64/libqcodec2_core.so',
    ): blob_fixup()
        .replace_needed('android.hardware.graphics.common-V5-ndk.so', 'android.hardware.graphics.common-V7-ndk.so'),
    (
        'vendor/bin/hw/vendor.qti.media.c2@1.0-service',
    ): blob_fixup()
        .replace_needed('android.hardware.media.c2-V1-ndk.so', 'android.hardware.media.c2-V2-ndk.so'),
    (
        'vendor/lib64/libaudioserviceexampleimpl.so',
    ): blob_fixup()
        .add_needed('libaudioutils_shim.so')
        .add_needed('libbluetooth_audio_session_aidl_shim.so'),
    'system_ext/lib64/libwfdmmsrc_system.so': blob_fixup()
        .replace_needed('libaudioclient.so', 'libaudiobase.so'),
    'system_ext/lib64/libwfdservice.so': blob_fixup()
        .add_needed('libaudiobase.so')
        .replace_needed('android.media.audio.common.types-V4-cpp.so', 'android.media.audio.common.types-V6-cpp.so'),
    'odm/lib64/libmiface.so': blob_fixup()
        .call(blob_fixup_miface_weak_nonsecure),
    'vendor/lib64/libmisoundfx_aosp_aidl_ext.so': blob_fixup()
        .call(blob_fixup_misoundfx_close_deadlock)
        .replace_needed(
            'android.hardware.audio.effect-V3-ndk.so',
            'android.hardware.audio.effect-V4-ndk.so',
        )
        .replace_needed(
            'android.media.audio.common.types-V4-ndk.so',
            'android.media.audio.common.types-V5-ndk.so',
        ),
    'vendor/lib64/libswspatializeraidl_ext.so': blob_fixup()
        .replace_needed(
            'android.hardware.audio.effect-V3-ndk.so',
            'android.hardware.audio.effect-V4-ndk.so',
        )
        .replace_needed(
            'android.media.audio.common.types-V4-ndk.so',
            'android.media.audio.common.types-V5-ndk.so',
        ),
    'vendor/lib64/soundfx/libspatializer_aosp_aidl_sve.so': blob_fixup()
        .replace_needed(
            'android.hardware.audio.core-V2-ndk.so',
            'android.hardware.audio.core-V4-ndk.so',
        )
        .replace_needed(
            'android.hardware.audio.effect-V3-ndk.so',
            'android.hardware.audio.effect-V4-ndk.so',
        )
        .replace_needed(
            'android.media.audio.common.types-V4-ndk.so',
            'android.media.audio.common.types-V5-ndk.so',
        ),
    (
        'vendor/etc/media_codecs_canoe_sku2.xml',
        'vendor/etc/media_codecs_canoe_sku3.xml',
        'vendor/etc/media_codecs_canoe_v2.xml',
        'vendor/etc/media_codecs_canoe_v3.xml',
    ): blob_fixup()
        .regex_replace('.*media_codecs_(google_audio|google_c2|google_telephony|google_video).*\n', ''),
    'vendor/etc/vintf/manifest/c2_manifest_vendor.xml': blob_fixup()
        .regex_replace(r'(\s*)(<name>android.hardware.media.c2</name>)(?:\s*<version>\d+</version>)?', r'\1\2\1<version>2</version>'),
    'vendor/etc/wifi/peach_v2/WCNSS_qcom_cfg.ini': blob_fixup()
        .regex_replace('gEnableEdcaParams=1', 'gEnableEdcaParams=0'),
}  # fmt: skip

module = ExtractUtilsModule(
    'sm8850-common',
    'xiaomi',
    blob_fixups=blob_fixups,
    lib_fixups=lib_fixups,
    namespace_imports=namespace_imports,
)

if __name__ == '__main__':
    utils = ExtractUtils.device(module)
    utils.run()
