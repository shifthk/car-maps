"""Fixtures."""

from pathlib import Path

import custom_components  # the test harness's own package, imported before this repo is on the path
import pytest

custom_components.__path__.append(str(Path(__file__).parents[1] / "custom_components"))


@pytest.fixture(autouse=True)
def auto_enable_custom_integrations(enable_custom_integrations):
    """Load custom_components/car_maps."""
    return
