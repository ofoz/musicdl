'''initialize'''
def __getattr__(name):
    # 首页和元数据歌单无需初始化音源内核，首次构造客户端时再加载。
    if name in ('MusicClientBuilder', 'BaseMusicClient', 'BuildMusicClient'):
        from . import sources
        return getattr(sources, name)
    raise AttributeError(name)

from .utils import (
    # classes
    BaseModuleBuilder, LoggerHandle, AudioLinkTester, WhisperLRC, QuarkParser, SongInfo, SongInfoUtils, RandomIPGenerator, LanZouYParser, HLSDownloader, LyricSearchClient, IOUtils, CmdArg, CmdOp, CommandBuilder, CommandModsApplier, FFmpegCommandFactory, FFprobeCommandFactory, MetaflacCommandFactory, NM3U8DLRECommandFactory, MP4BoxCommandFactory, Mp4DecryptCommandFactory, AmdecryptCommandFactory,
    FFprobeAudioCodecCommand, ExtractAudioFromVideoFFmpegCommand, ConvertImageToJpegFFmpegCommand, FFmpegDecryptRemuxCommand, MetaflacBlockCommand, MetaflacListPictureCommand, MetaflacRemovePictureCommand, MetaflacExportPictureCommand, MetaflacImportPictureCommand, NM3U8DLREDownloadCommand, MP4BoxAddCommand, Mp4DecryptCommand, AmdecryptCommand,
    # functions
    cachecookies, resp2json, isvalidresp, safeextractfromdict, printfullline, usesearchheaderscookies, printtable, usedownloadheaderscookies, useparseheaderscookies, legalizestring, optionalimport, cookies2dict, cookies2string, 
    extractdurationsecondsfromlrc, optionalimportfrom, searchdictbykey, cursorpickintable, obtainhostname, hostmatchessuffix, smarttrunctable, colorize, dedupkeeporder, hashablesth, safefunctioncall,
    # lambda functions
    cleanlrc,
)

# 保持原有的批量导入接口。
__all__ = [name for name in globals() if not name.startswith('_')] + [
    'MusicClientBuilder', 'BaseMusicClient', 'BuildMusicClient',
]
