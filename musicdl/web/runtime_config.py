"""从独立配置文件读取可即时调整的网页功能。"""
import json
import os
from pathlib import Path


DEFAULT_CONFIG_PATH = Path(__file__).resolve().parents[2] / 'config/runtime.json'


class RuntimeConfig:
    def __init__(self, path=None):
        self.path = Path(path or os.environ.get('MUSICDL_RUNTIME_CONFIG') or DEFAULT_CONFIG_PATH)

    def downloads_enabled(self):
        # 每次读取最新文件，也支持编辑器通过原子替换保存；异常时默认关闭。
        try:
            with self.path.open(encoding='utf-8-sig') as handle:
                config = json.load(handle)
        except (OSError, ValueError, UnicodeError):
            return False
        return isinstance(config, dict) and config.get('allow_download') is True
