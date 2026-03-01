"""Test suite for example application."""

import pytest
from example_app import greet, add


def test_greet_default():
    """Test greet function with default parameter."""
    assert greet() == "Hello, World!"


def test_greet_with_name():
    """Test greet function with custom name."""
    assert greet("Alice") == "Hello, Alice!"


def test_add():
    """Test add function."""
    assert add(2, 3) == 5
    assert add(-1, 1) == 0
    assert add(0, 0) == 0


# Deliberately failing test (commented out for passing builds)
# def test_failing_example():
#     """Example of a failing test - kept commented out."""
#     assert False, "This test is deliberately failing"


@pytest.mark.parametrize("a,b,expected", [
    (1, 2, 3),
    (10, 20, 30),
    (-5, 5, 0),
])
def test_add_parametrized(a, b, expected):
    """Test add function with multiple inputs."""
    assert add(a, b) == expected
