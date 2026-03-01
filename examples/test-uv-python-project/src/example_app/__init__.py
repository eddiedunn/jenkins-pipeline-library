"""Example application for testing UV Python pipeline."""


def greet(name: str = "World") -> str:
    """Return a greeting message.

    Args:
        name: The name to greet (default: "World")

    Returns:
        A greeting string
    """
    return f"Hello, {name}!"


def add(a: int, b: int) -> int:
    """Add two numbers.

    Args:
        a: First number
        b: Second number

    Returns:
        Sum of a and b
    """
    return a + b


if __name__ == "__main__":
    print(greet())
